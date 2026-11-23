"""Poll SQS, process score images, and publish recognition events."""

from __future__ import annotations

import hashlib
import logging
from contextlib import closing
from dataclasses import dataclass
from pathlib import Path
from tempfile import TemporaryDirectory
from typing import TYPE_CHECKING, Protocol

from botocore.exceptions import BotoCoreError, ClientError
from pydantic import ValidationError

from orci_ai.contracts import RecognitionFailed, RecognitionRequest, RecognitionSucceeded, S3Object
from orci_ai.pipeline import (
    MAX_IMAGE_BYTES,
    MAX_XML_BYTES,
    Artifact,
    InvalidImage,
    PipelineError,
    parse_music_xml,
)

if TYPE_CHECKING:
    from mypy_boto3_s3 import S3Client
    from mypy_boto3_s3.type_defs import GetObjectOutputTypeDef
    from mypy_boto3_sqs import SQSClient

LOGGER = logging.getLogger(__name__)


class Recognizer(Protocol):
    def recognize(self, source: Path) -> Artifact: ...


@dataclass(frozen=True, slots=True)
class WorkerConfig:
    request_queue_url: str
    result_queue_url: str
    input_bucket: str
    result_bucket: str
    visibility_timeout: int

    def __post_init__(self) -> None:
        if self.request_queue_url == self.result_queue_url:
            raise ValueError("Use separate request and result queues")
        if self.request_queue_url.endswith(".fifo") or self.result_queue_url.endswith(".fifo"):
            raise ValueError("Use SQS Standard queues")


class InvalidSource(ValueError):
    """The request references a source outside the configured input bucket."""


def object_bytes(response: GetObjectOutputTypeDef, limit: int) -> bytes:
    with closing(response["Body"]) as stream:
        if response["ContentLength"] > limit:
            raise InvalidImage("S3 object exceeds the supported size")
        data = stream.read(limit + 1)
    if len(data) > limit:
        raise InvalidImage("S3 object exceeds the supported size")
    return data


@dataclass(frozen=True, slots=True)
class Worker:
    config: WorkerConfig
    s3: S3Client
    sqs: SQSClient
    pipeline: Recognizer

    def poll_once(self, wait_time: int = 20) -> int:
        response = self.sqs.receive_message(
            QueueUrl=self.config.request_queue_url,
            MaxNumberOfMessages=1,
            WaitTimeSeconds=wait_time,
            VisibilityTimeout=self.config.visibility_timeout,
        )
        for message in response.get("Messages", []):
            try:
                job = RecognitionRequest.model_validate_json(message["Body"])
                event = self.process(job)
                self.sqs.send_message(
                    QueueUrl=self.config.result_queue_url,
                    MessageBody=event.model_dump_json(by_alias=True, exclude_none=True),
                )
                self.sqs.delete_message(
                    QueueUrl=self.config.request_queue_url,
                    ReceiptHandle=message["ReceiptHandle"],
                )
                LOGGER.info("Published %s result for job %s", event.status, job.job_id)
            except (
                ValidationError,
                KeyError,
                PipelineError,
                BotoCoreError,
                ClientError,
                OSError,
                InvalidImage,
            ) as exc:
                LOGGER.warning(
                    "Request left for retry or dead-letter delivery (%s)", type(exc).__name__
                )
                return 1
        return 0

    def process(self, job: RecognitionRequest) -> RecognitionSucceeded | RecognitionFailed:
        if job.source.bucket != self.config.input_bucket:
            return RecognitionFailed(
                job_id=job.job_id, version_id=job.version_id, error_code="invalid_source"
            )
        prefix = f"recognition/{job.version_id}/{job.job_id}"
        score_key = f"{prefix}/score.musicxml"
        metadata_key = f"{prefix}/metadata.json"
        request_hash = hashlib.sha256(job.model_dump_json().encode("utf-8")).hexdigest()
        artifact = self._existing_artifact(score_key, request_hash)
        if artifact is None:
            try:
                artifact = self._recognize(job.source)
            except InvalidImage:
                return RecognitionFailed(
                    job_id=job.job_id, version_id=job.version_id, error_code="invalid_image"
                )
            try:
                self.s3.put_object(
                    Bucket=self.config.result_bucket,
                    Key=score_key,
                    Body=artifact.music_xml,
                    ContentType="application/vnd.recordare.musicxml+xml",
                    Metadata={"request-sha256": request_hash},
                    IfNoneMatch="*",
                )
            except ClientError as exc:
                if exc.response["Error"]["Code"] not in {"PreconditionFailed", "412"}:
                    raise
                winner = self._existing_artifact(score_key, request_hash)
                if winner is None:
                    raise PipelineError("Concurrent result is no longer available") from exc
                artifact = winner
        self.s3.put_object(
            Bucket=self.config.result_bucket,
            Key=metadata_key,
            Body=artifact.metadata.model_dump_json(by_alias=True).encode("utf-8"),
            ContentType="application/json",
        )
        return RecognitionSucceeded(
            job_id=job.job_id,
            version_id=job.version_id,
            music_xml=S3Object(bucket=self.config.result_bucket, key=score_key),
            metadata=S3Object(bucket=self.config.result_bucket, key=metadata_key),
        )

    def _recognize(self, source: S3Object) -> Artifact:
        if source.s3_version_id is None:
            response = self.s3.get_object(Bucket=source.bucket, Key=source.key)
        else:
            response = self.s3.get_object(
                Bucket=source.bucket, Key=source.key, VersionId=source.s3_version_id
            )
        with TemporaryDirectory(prefix="orci-source-") as directory:
            path = Path(directory) / "uploaded-image"
            path.write_bytes(object_bytes(response, MAX_IMAGE_BYTES))
            return self.pipeline.recognize(path)

    def _existing_artifact(self, key: str, request_hash: str) -> Artifact | None:
        try:
            response = self.s3.get_object(Bucket=self.config.result_bucket, Key=key)
        except ClientError as exc:
            if exc.response["Error"]["Code"] in {"NoSuchKey", "404", "NotFound"}:
                return None
            raise
        if response.get("Metadata", {}).get("request-sha256") != request_hash:
            response["Body"].close()
            raise PipelineError("Stored result does not match the recognition request")
        return parse_music_xml(object_bytes(response, MAX_XML_BYTES))

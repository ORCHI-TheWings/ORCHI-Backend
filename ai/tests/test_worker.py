"""Exercise acknowledgement order and repeated delivery without AWS credentials."""

import hashlib
from io import BytesIO
from pathlib import Path
from unittest import TestCase

import boto3
from botocore.response import StreamingBody
from botocore.stub import Stubber

from orci_ai.contracts import RecognitionRequest, RecognitionSucceeded, S3Object
from orci_ai.pipeline import Artifact, parse_music_xml
from orci_ai.worker import Worker, WorkerConfig

SCORE = (
    b'<score-partwise version="4.0"><part-list><score-part id="P1"/></part-list>'
    b'<part id="P1"><measure number="1"/></part></score-partwise>'
)
REQUEST = RecognitionRequest(
    schema_version=1,
    job_id="job-1",
    version_id="version-1",
    user_id="user-1",
    group_id="group-1",
    source=S3Object(bucket="orci-input", key="input.png"),
)
CONFIG = WorkerConfig(
    request_queue_url="https://sqs.us-east-1.amazonaws.com/000000000000/requests",
    result_queue_url="https://sqs.us-east-1.amazonaws.com/000000000000/results",
    input_bucket="orci-input",
    result_bucket="orci-output",
    visibility_timeout=480,
)


class UnusedRecognizer:
    def recognize(self, source: Path) -> Artifact:
        raise AssertionError(f"An existing result should be reused: {source}")


class SampleRecognizer:
    def recognize(self, source: Path) -> Artifact:
        if source.read_bytes() != b"source-image":
            raise AssertionError("Worker did not pass the downloaded source to recognition")
        return parse_music_xml(SCORE)


class WorkerTests(TestCase):
    def test_first_delivery_reads_and_writes_the_score(self) -> None:
        self._poll_result(replay=False, publish_fails=False)

    def test_replayed_result_is_published_and_acknowledged(self) -> None:
        self._poll_result(replay=True, publish_fails=False)

    def test_publish_failure_leaves_the_request_unacknowledged(self) -> None:
        self._poll_result(replay=True, publish_fails=True)

    def _poll_result(self, replay: bool, publish_fails: bool) -> None:
        session = boto3.session.Session(
            aws_access_key_id="test", aws_secret_access_key="test", region_name="us-east-1"
        )
        s3 = session.client("s3")
        sqs = session.client("sqs")
        s3_stub = Stubber(s3)
        sqs_stub = Stubber(sqs)
        score_key = "recognition/version-1/job-1/score.musicxml"
        metadata_key = "recognition/version-1/job-1/metadata.json"
        request_hash = hashlib.sha256(REQUEST.model_dump_json().encode()).hexdigest()
        if replay:
            s3_stub.add_response(
                "get_object",
                {
                    "Body": StreamingBody(BytesIO(SCORE), len(SCORE)),
                    "ContentLength": len(SCORE),
                    "Metadata": {"request-sha256": request_hash},
                },
                {"Bucket": CONFIG.result_bucket, "Key": score_key},
            )
        else:
            s3_stub.add_client_error(
                "get_object",
                "NoSuchKey",
                expected_params={"Bucket": CONFIG.result_bucket, "Key": score_key},
            )
            uploaded = b"source-image"
            s3_stub.add_response(
                "get_object",
                {
                    "Body": StreamingBody(BytesIO(uploaded), len(uploaded)),
                    "ContentLength": len(uploaded),
                },
                {"Bucket": REQUEST.source.bucket, "Key": REQUEST.source.key},
            )
            s3_stub.add_response(
                "put_object",
                {},
                {
                    "Bucket": CONFIG.result_bucket,
                    "Key": score_key,
                    "Body": SCORE,
                    "ContentType": "application/vnd.recordare.musicxml+xml",
                    "Metadata": {"request-sha256": request_hash},
                    "IfNoneMatch": "*",
                },
            )
        s3_stub.add_response(
            "put_object",
            {},
            {
                "Bucket": CONFIG.result_bucket,
                "Key": metadata_key,
                "Body": parse_music_xml(SCORE).metadata.model_dump_json(by_alias=True).encode(),
                "ContentType": "application/json",
            },
        )
        sqs_stub.add_response(
            "receive_message",
            {
                "Messages": [
                    {"Body": REQUEST.model_dump_json(by_alias=True), "ReceiptHandle": "receipt"}
                ]
            },
            {
                "QueueUrl": CONFIG.request_queue_url,
                "MaxNumberOfMessages": 1,
                "WaitTimeSeconds": 20,
                "VisibilityTimeout": 480,
            },
        )
        event = RecognitionSucceeded(
            job_id=REQUEST.job_id,
            version_id=REQUEST.version_id,
            music_xml=S3Object(bucket=CONFIG.result_bucket, key=score_key),
            metadata=S3Object(bucket=CONFIG.result_bucket, key=metadata_key),
        )
        send_args = {
            "QueueUrl": CONFIG.result_queue_url,
            "MessageBody": event.model_dump_json(by_alias=True, exclude_none=True),
        }
        if publish_fails:
            sqs_stub.add_client_error(
                "send_message", "ServiceUnavailable", expected_params=send_args
            )
        else:
            sqs_stub.add_response("send_message", {}, send_args)
            sqs_stub.add_response(
                "delete_message",
                {},
                {"QueueUrl": CONFIG.request_queue_url, "ReceiptHandle": "receipt"},
            )
        with s3_stub, sqs_stub:
            recognizer = UnusedRecognizer() if replay else SampleRecognizer()
            worker = Worker(config=CONFIG, s3=s3, sqs=sqs, pipeline=recognizer)
            self.assertEqual(worker.poll_once(), 1 if publish_fails else 0)
            s3_stub.assert_no_pending_responses()
            sqs_stub.assert_no_pending_responses()

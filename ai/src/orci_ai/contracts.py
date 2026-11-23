"""Versioned queue contracts shared with the API server."""

from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, StringConstraints
from pydantic.alias_generators import to_camel

Identifier = Annotated[str, StringConstraints(pattern=r"^[A-Za-z0-9_-]{1,128}$")]
NonEmpty = Annotated[str, StringConstraints(min_length=1)]


class WireModel(BaseModel):
    model_config = ConfigDict(
        alias_generator=to_camel,
        validate_by_alias=True,
        validate_by_name=True,
        extra="forbid",
        frozen=True,
        strict=True,
    )


class S3Object(WireModel):
    bucket: NonEmpty
    key: NonEmpty
    s3_version_id: NonEmpty | None = None


class RecognitionRequest(WireModel):
    schema_version: Literal[1]
    job_id: Identifier
    version_id: Identifier
    user_id: Identifier
    group_id: Identifier
    source: S3Object


class ScoreMetadata(WireModel):
    music_xml_version: str | None
    title: str | None
    part_count: int
    score_audio_offset_ms: int | None = None


class RecognitionEvent(WireModel):
    schema_version: Literal[1] = 1
    job_id: Identifier
    version_id: Identifier


class RecognitionSucceeded(RecognitionEvent):
    status: Literal["succeeded"] = "succeeded"
    music_xml: S3Object
    metadata: S3Object


class RecognitionFailed(RecognitionEvent):
    status: Literal["failed"] = "failed"
    error_code: Literal["invalid_image", "invalid_source"]

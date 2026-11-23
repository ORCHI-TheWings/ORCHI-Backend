"""Restore a JPEG or PNG, run OMR, and validate its MusicXML export."""

from __future__ import annotations

import logging
import shutil
import subprocess
from dataclasses import dataclass
from pathlib import Path
from tempfile import TemporaryDirectory
from xml.etree.ElementTree import ParseError
from zipfile import BadZipFile, ZipFile

import cv2
import numpy as np
from defusedxml.common import DefusedXmlException
from defusedxml.ElementTree import fromstring
from PIL import Image, ImageOps, UnidentifiedImageError

from orci_ai.contracts import ScoreMetadata

LOGGER = logging.getLogger(__name__)
MAX_IMAGE_BYTES = 20 * 1024 * 1024
MAX_IMAGE_PIXELS = 24_000_000
MAX_RESTORED_PIXELS = 48_000_000
MAX_XML_BYTES = 16 * 1024 * 1024


class InvalidImage(ValueError):
    """The uploaded source cannot be recognized as a supported image."""


class PipelineError(RuntimeError):
    """A configured recognition stage could not produce an artifact."""


@dataclass(frozen=True, slots=True)
class Artifact:
    music_xml: bytes
    metadata: ScoreMetadata


def resolve_engine(command: str) -> Path:
    executable = shutil.which(command)
    if executable is None:
        raise PipelineError(f"Engine not found: {command}")
    return Path(executable).resolve()


def run_engine(command: list[str], timeout: int, stage: str) -> None:
    try:
        subprocess.run(
            command,
            check=True,
            timeout=timeout,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
    except (OSError, subprocess.SubprocessError) as exc:
        raise PipelineError(f"{stage} did not complete: {type(exc).__name__}") from exc


def read_bounded(path: Path, limit: int) -> bytes:
    with path.open("rb") as stream:
        data = stream.read(limit + 1)
    if len(data) > limit:
        raise PipelineError("Artifact exceeds the supported size")
    return data


def parse_music_xml(data: bytes) -> Artifact:
    try:
        root = fromstring(data)
    except (ParseError, DefusedXmlException) as exc:
        raise PipelineError("Invalid MusicXML export") from exc
    if root.tag not in {"score-partwise", "score-timewise"}:
        raise PipelineError("Export is not a MusicXML score")
    parts = root.findall("./part-list/score-part")
    if not parts or not root.findall(
        "./part/measure" if root.tag == "score-partwise" else "./measure"
    ):
        raise PipelineError("MusicXML has no parts or measures")
    title = root.findtext("./work/work-title") or root.findtext("./movement-title")
    metadata = ScoreMetadata(
        music_xml_version=root.get("version"),
        title=title,
        part_count=len(parts),
    )
    return Artifact(music_xml=data, metadata=metadata)


def read_export(path: Path) -> Artifact:
    if path.suffix.lower() != ".mxl":
        return parse_music_xml(read_bounded(path, MAX_XML_BYTES))
    try:
        with ZipFile(path) as archive:
            with archive.open("META-INF/container.xml") as stream:
                manifest_data = stream.read(64 * 1024 + 1)
            if len(manifest_data) > 64 * 1024:
                raise PipelineError("MusicXML container manifest is too large")
            manifest = fromstring(manifest_data)
            score_file = manifest.find("./{*}rootfiles/{*}rootfile")
            score_path = score_file.get("full-path") if score_file is not None else None
            if not score_path:
                raise PipelineError("MusicXML container has no score entry")
            with archive.open(score_path) as stream:
                data = stream.read(MAX_XML_BYTES + 1)
            if len(data) > MAX_XML_BYTES:
                raise PipelineError("MusicXML exceeds the supported size")
    except (BadZipFile, KeyError, ParseError, DefusedXmlException, NotImplementedError) as exc:
        raise PipelineError("Invalid compressed MusicXML export") from exc
    return parse_music_xml(data)


@dataclass(frozen=True, slots=True)
class Restoration:
    real_esrgan: Path | None = None
    timeout: int = 180

    def prepare(self, source: Path, output: Path, work: Path) -> None:
        normalized = work / "normalized.png"
        pixels = self._normalize(source, normalized)
        restored = normalized
        if self.real_esrgan is not None and pixels * 16 <= MAX_RESTORED_PIXELS:
            restored = work / "restored.png"
            run_engine(
                [
                    str(self.real_esrgan),
                    "-i",
                    str(normalized),
                    "-o",
                    str(restored),
                    "-m",
                    str(self.real_esrgan.parent / "models"),
                    "-n",
                    "realesrgan-x4plus",
                    "-s",
                    "4",
                ],
                self.timeout,
                "Real-ESRGAN restoration",
            )
        elif self.real_esrgan is not None:
            LOGGER.info("Bilateral-only processing selected for a high-resolution source")
        image = cv2.imdecode(np.frombuffer(restored.read_bytes(), dtype=np.uint8), cv2.IMREAD_COLOR)
        if image is None:
            raise PipelineError("Cannot decode the restoration result")
        filtered = cv2.bilateralFilter(image, 9, 50, 50)
        success, encoded = cv2.imencode(".png", filtered)
        if not success:
            raise PipelineError("Cannot encode the restored image")
        output.write_bytes(encoded.tobytes())

    @staticmethod
    def _normalize(source: Path, output: Path) -> int:
        if source.stat().st_size > MAX_IMAGE_BYTES:
            raise InvalidImage("Input exceeds the supported file size")
        try:
            with Image.open(source, formats=["JPEG", "PNG"]) as image:
                pixels = image.width * image.height
                if pixels > MAX_IMAGE_PIXELS or getattr(image, "n_frames", 1) != 1:
                    raise InvalidImage("Use one JPEG or PNG within the supported dimensions")
                oriented = ImageOps.exif_transpose(image)
                rgba = oriented.convert("RGBA")
                white = Image.new("RGBA", rgba.size, (255, 255, 255, 255))
                Image.alpha_composite(white, rgba).convert("RGB").save(output)
        except (UnidentifiedImageError, OSError, Image.DecompressionBombError) as exc:
            raise InvalidImage("Cannot read the source as a JPEG or PNG") from exc
        return pixels


@dataclass(frozen=True, slots=True)
class RecognitionPipeline:
    restoration: Restoration
    audiveris: Path
    timeout: int = 180

    def recognize(self, source: Path) -> Artifact:
        with TemporaryDirectory(prefix="orci-recognition-") as directory:
            work = Path(directory)
            image = work / "score.png"
            self.restoration.prepare(source, image, work)
            target = work / "exports"
            target.mkdir()
            run_engine(
                [
                    str(self.audiveris),
                    "-batch",
                    "-transcribe",
                    "-export",
                    "-output",
                    str(target),
                    "--",
                    str(image),
                ],
                self.timeout,
                "Audiveris recognition",
            )
            exports = [
                path
                for path in target.rglob("*")
                if path.is_file() and path.suffix.lower() in {".mxl", ".musicxml", ".xml"}
            ]
            if len(exports) != 1:
                raise PipelineError("Expected one MusicXML score from a single input image")
            return read_export(exports[0])

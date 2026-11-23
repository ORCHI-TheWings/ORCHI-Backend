"""Run a local score pipeline or the AWS queue worker."""

from __future__ import annotations

import argparse
import logging
import os
from collections.abc import Callable
from pathlib import Path
from tempfile import TemporaryDirectory

import boto3
from botocore.config import Config
from botocore.exceptions import BotoCoreError, ClientError

from orci_ai.pipeline import PipelineError, RecognitionPipeline, Restoration, resolve_engine
from orci_ai.worker import Worker, WorkerConfig

LOGGER = logging.getLogger(__name__)


def required_env(name: str) -> str:
    value = os.getenv(name)
    if not value:
        raise ValueError(f"Set {name} before starting the worker")
    return value


def restoration(timeout: int) -> Restoration:
    command = os.getenv("ORCI_REAL_ESRGAN_EXECUTABLE")
    return Restoration(real_esrgan=resolve_engine(command) if command else None, timeout=timeout)


def pipeline(timeout: int) -> RecognitionPipeline:
    return RecognitionPipeline(
        restoration=restoration(timeout),
        audiveris=resolve_engine(os.getenv("ORCI_AUDIVERIS_EXECUTABLE", "Audiveris")),
        timeout=timeout,
    )


def prepare_local(args: argparse.Namespace) -> int:
    source = Path(args.image).resolve(strict=True)
    output = Path(args.output).resolve()
    if output == source or output.suffix.lower() != ".png":
        raise ValueError("Choose a different .png output path")
    output.parent.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(prefix="orci-preprocess-") as directory:
        restoration(args.timeout).prepare(source, output, Path(directory))
    LOGGER.info("Saved restored image to %s", output)
    return 0


def recognize_local(args: argparse.Namespace) -> int:
    source = Path(args.image).resolve(strict=True)
    output = Path(args.output_dir).resolve()
    artifact = pipeline(args.timeout).recognize(source)
    output.mkdir(parents=True, exist_ok=True)
    (output / "score.musicxml").write_bytes(artifact.music_xml)
    (output / "metadata.json").write_text(
        artifact.metadata.model_dump_json(by_alias=True, indent=2) + "\n", encoding="utf-8"
    )
    LOGGER.info("Saved MusicXML and metadata to %s", output)
    return 0


def run_worker(args: argparse.Namespace) -> int:
    config = WorkerConfig(
        request_queue_url=required_env("ORCI_REQUEST_QUEUE_URL"),
        result_queue_url=required_env("ORCI_RESULT_QUEUE_URL"),
        input_bucket=required_env("ORCI_INPUT_BUCKET"),
        result_bucket=required_env("ORCI_RESULT_BUCKET"),
        visibility_timeout=2 * args.timeout + 120,
    )
    recognizer = pipeline(args.timeout)
    session = boto3.session.Session()
    client_config = Config(connect_timeout=5, read_timeout=25, retries={"total_max_attempts": 2})
    worker = Worker(
        config=config,
        s3=session.client("s3", config=client_config),
        sqs=session.client("sqs", config=client_config),
        pipeline=recognizer,
    )
    if args.once:
        return worker.poll_once(wait_time=1)
    LOGGER.info("Waiting for recognition requests")
    while True:
        worker.poll_once()


def parse_timeout(text: str) -> int:
    timeout = int(text)
    if not 1 <= timeout <= 3600:
        raise argparse.ArgumentTypeError("Stage timeout must be between 1 and 3600 seconds")
    return timeout


def main(argv: list[str] | None = None) -> int:
    logging.basicConfig(level=logging.INFO, format="%(levelname)s %(message)s")
    parser = argparse.ArgumentParser(description=__doc__)
    options = parser.add_subparsers(dest="command", required=True)
    preprocess = options.add_parser("preprocess", help="Restore an image to PNG")
    preprocess.add_argument("image", type=Path)
    preprocess.add_argument("output", type=Path)
    recognize = options.add_parser("recognize", help="Generate MusicXML and metadata locally")
    recognize.add_argument("image", type=Path)
    recognize.add_argument("--output-dir", type=Path, required=True)
    worker = options.add_parser("worker", help="Poll SQS and publish recognition events")
    worker.add_argument("--once", action="store_true", help="Poll the queue once")
    for command in (preprocess, recognize, worker):
        command.add_argument(
            "--timeout", type=parse_timeout, default=180, help="Engine timeout in seconds"
        )
    args = parser.parse_args(argv)
    commands: dict[str, Callable[[argparse.Namespace], int]] = {
        "preprocess": prepare_local,
        "recognize": recognize_local,
        "worker": run_worker,
    }
    try:
        return commands[args.command](args)
    except KeyboardInterrupt:
        return 130
    except (PipelineError, ValueError, OSError, BotoCoreError, ClientError) as exc:
        LOGGER.error("%s", exc)
        return 1

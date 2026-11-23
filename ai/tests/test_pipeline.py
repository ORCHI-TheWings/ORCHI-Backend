"""Protect the compressed export and local image boundaries."""

from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase
from zipfile import ZipFile

from PIL import Image

from orci_ai.pipeline import PipelineError, Restoration, read_export


class PipelineTests(TestCase):
    def test_restoration_writes_a_png(self) -> None:
        with TemporaryDirectory() as temp:
            work = Path(temp)
            source = work / "input.jpg"
            target = work / "result.png"
            Image.new("RGB", (48, 32), "white").save(source)
            Restoration().prepare(source, target, work)
            with Image.open(target) as restored:
                self.assertEqual(restored.format, "PNG")
                self.assertEqual(restored.size, (48, 32))

    def test_mxl_loads_only_the_declared_score(self) -> None:
        manifest = b"""<container xmlns="urn:container">
            <rootfiles><rootfile full-path="sheets/score.musicxml"/></rootfiles></container>"""
        xml = b"""<score-partwise version="4.0"><movement-title>Test</movement-title>
            <part-list><score-part id="P1"/></part-list><part id="P1"><measure number="1"/>
            </part></score-partwise>"""
        with TemporaryDirectory() as temp:
            work = Path(temp) / "export"
            work.mkdir()
            path = work / "score.mxl"
            with ZipFile(path, "w") as container:
                container.writestr("META-INF/container.xml", manifest)
                container.writestr("sheets/score.musicxml", xml)
                container.writestr("../unrelated.xml", b"<unrelated/>")
            result = read_export(path)
            self.assertEqual(result.music_xml, xml)
            self.assertEqual(result.metadata.title, "Test")
            self.assertEqual(result.metadata.part_count, 1)
            self.assertIsNone(result.metadata.score_audio_offset_ms)
            self.assertFalse((Path(temp) / "unrelated.xml").is_file())

    def test_an_empty_export_is_not_a_score(self) -> None:
        with TemporaryDirectory() as temp:
            path = Path(temp) / "empty.musicxml"
            path.write_bytes(b"<score-partwise/>")
            with self.assertRaises(PipelineError):
                read_export(path)

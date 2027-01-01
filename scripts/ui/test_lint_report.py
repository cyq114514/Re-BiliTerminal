import tempfile
import unittest
from pathlib import Path
from xml.etree.ElementTree import ParseError

from lint_report import summarize


class LintReportTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.directory = Path(temp.name)
        self.xml = self.directory / "lint-results-debug.xml"
        self.html = self.directory / "lint-results-debug.html"
        self.html.write_text("<html/>")

    def test_report_only(self):
        self.xml.write_text('<issues format="6"/>')
        self.assertIn("NO_FINDINGS", summarize(self.directory))
        self.xml.write_text('<issues format="6">' + ''.join(
            f'<issue severity="{level}" id="x" message="::error::"/>'
            for level in ("Error", "Fatal", "Warning")) + '</issues>')
        message = summarize(self.directory)
        self.assertIn("FINDINGS | errors incl. fatal: 2 | warnings: 1", message)
        self.assertNotIn("::error::", message)

    def test_bad_or_missing_reports(self):
        with self.assertRaises(FileNotFoundError):
            summarize(self.directory)
        for xml in ('<issues', '<html/>', '<issues format="6"><issue/></issues>'):
            self.xml.write_text(xml)
            with self.assertRaises((ParseError, ValueError)):
                summarize(self.directory)
        self.xml.write_text('<issues format="6"/>')
        self.html.write_text('')
        with self.assertRaises(ValueError):
            summarize(self.directory)

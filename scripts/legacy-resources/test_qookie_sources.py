"""Run the production fixture path checks against real isolated host filesystem entries."""
from pathlib import Path
import subprocess
import tempfile
import unittest


class QookieSources(unittest.TestCase):
    def test_actual_directory_aliases_stale_sources_and_links(self):
        source = (Path(__file__).resolve().parents[2] /
                  "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/LegacyQookieSources.java")
        with tempfile.TemporaryDirectory() as temp:
            harness = Path(temp) / "Sources.java"
            harness.write_text("""import java.io.*;
import java.nio.file.*;
class Sources {
    interface Op {void run() throws IOException;}
    static void reject(Op op) throws IOException {
        try { op.run(); } catch (IOException expected) { return; }
        throw new AssertionError("unexpected acceptance");
    }
    public static void main(String[] args) throws Exception {
        Path root = Path.of(".").toRealPath(), data = Files.createDirectory(root.resolve("app"));
        Path alias = Files.createSymbolicLink(root.resolve("alias"), data);
        Path files = Files.createDirectory(data.resolve("files"));
        Path sentinel = Files.writeString(root.resolve("sentinel"), "preserve");
        String name = "qookie-geometry";
        File dir = LegacyQookieSources.directory(alias.toFile(), files.toFile(), name, true);
        reject(() -> LegacyQookieSources.directory(data.toFile(), files.toFile(), name, true));
        reject(() -> LegacyQookieSources.directory(data.toFile(), root.toFile(), name, false));
        String item = "qookie-window-240x240-288-hud-135.png.b64";
        File original = LegacyQookieSources.regular(dir, item, true);
        Files.writeString(original.toPath(), "first");
        if (!original.equals(LegacyQookieSources.regular(dir, item, false))) throw new AssertionError();
        reject(() -> LegacyQookieSources.regular(dir, item, true));
        reject(() -> LegacyQookieSources.regular(dir, "../outside.png.b64", true));
        Files.delete(original.toPath());
        Files.createSymbolicLink(original.toPath(), sentinel);
        reject(() -> LegacyQookieSources.regular(dir, item, false));
        reject(() -> LegacyQookieSources.regular(dir, item, true));
        Files.delete(original.toPath());
        Files.delete(dir.toPath());
        for (Path dest : new Path[]{root, root.resolve("missing")}) {
            Files.createSymbolicLink(dir.toPath(), dest);
            reject(() -> LegacyQookieSources.directory(data.toFile(), files.toFile(), name, true));
            reject(() -> LegacyQookieSources.directory(data.toFile(), files.toFile(), name, false));
            Files.delete(dir.toPath());
        }
        Files.delete(files);
        Files.createSymbolicLink(files, root);
        reject(() -> LegacyQookieSources.directory(data.toFile(), files.toFile(), name, true));
        if (!Files.readString(sentinel).equals("preserve")) throw new AssertionError();
    }
}
""" + source.read_text().split("import java.io.IOException;", 1)[1])
            subprocess.run(["java", str(harness)], cwd=temp, check=True, timeout=30)

"""Report raw :app:lintDebug exits/errors for BOTH trees. This is not a product PR gate."""
from collections import Counter
from pathlib import Path
import sys
from xml.etree import ElementTree as ET


def read(folder):
    status = int((folder / "gradle.exit").read_text().strip())
    subject = (folder / "subject.txt").read_text().split()[:2]
    root = ET.parse(folder / "lint.xml").getroot()   # missing XML is not a clean build
    if root.tag != "issues" or not root.get("format"):
        raise ValueError(f"invalid lint XML: {folder}")
    severity = Counter()
    findings = Counter()
    for issue in root.findall("issue"):
        level = issue.attrib["severity"]
        severity[level] += 1
        if level in ("Fatal", "Error"):
            # Exclude line numbers: moving a file's existing finding is not a new finding.
            # This signature+count is diagnostic only; XML retains exact message/path/locations.
            loc = issue.find("location")
            path = "" if loc is None else loc.get("file", "")
            prefix = f"/{folder.name}/"
            path = path.split(prefix, 1)[-1].replace("\\", "/")
            findings[(issue.attrib["id"], path, issue.attrib.get("message", ""))] += 1
    if not status and findings:
        raise ValueError(f"lint has errors but Gradle returned 0: {folder}")
    return status, severity, findings, subject


def main(args):
    baseline, candidate = [read(Path(args[0]) / lane) for lane in ("baseline", "candidate")]
    for name, (status, severity, _, subject) in zip(("BASE", "CANDIDATE"), (baseline, candidate)):
        print(f"{name}: commit {subject[0]} tree {subject[1]}; full :app:lintDebug exit={status}; "
              f"raw counts={dict(sorted(severity.items()))}")
    for title, delta in (("new/increased error signatures", candidate[2] - baseline[2]),
                         ("removed/decreased error signatures", baseline[2] - candidate[2])):
        print(f"{title}: {sum(delta.values())}; by lint ID={dict(sorted(Counter(k[0] for k in delta.elements()).items()))}")
    print("Read both raw XML reports and inspect changed findings. Existing lint errors are NOT a pass.")
    return int(bool(baseline[0] or candidate[0]))  # Keep the one-off job red if either lint was red.


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))

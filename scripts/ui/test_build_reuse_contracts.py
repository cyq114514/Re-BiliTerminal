from pathlib import Path
import unittest

import yaml

ROOT = Path(__file__).resolve().parents[2]
WF = ROOT / ".github" / "workflows"


def load(name):
    return yaml.load((WF / name).read_text(encoding="utf-8"), Loader=yaml.BaseLoader)


def run_text(spec, job):
    return "\n".join(str(s.get("run", "")) for s in spec["jobs"][job]["steps"] if isinstance(s, dict))


def uses_step(spec, job, prefix):
    return [s for s in spec["jobs"][job]["steps"]
            if isinstance(s, dict) and str(s.get("uses", "")).startswith(prefix)]


def check_recommend(spec):
    problems = []
    if set(spec["jobs"]) != {"pair", "layout"}:
        problems.append("jobs")
    pair, layout = spec["jobs"]["pair"], spec["jobs"]["layout"]
    if layout.get("needs") != "pair":
        problems.append("layout must need pair")
    if "gradlew" in run_text(spec, "layout") or uses_step(spec, "layout", "actions/setup-java@"):
        problems.append("layout must not compile")
    if str(pair.get("outputs", {}).get("artifact_id", "")).strip() == "":
        problems.append("missing artifact output")
    matrix = layout.get("strategy", {}).get("matrix", {}).get("include", [])
    keep = {(x.get("api"), x.get("shape")) for x in matrix}
    if keep != {("19", "square"), ("30", "round")}:
        problems.append("matrix changed")
    downloads = uses_step(spec, "layout", "actions/download-artifact@")
    if len(downloads) != 1 or downloads[0].get("with", {}).get("artifact-ids") != "${{ needs.pair.outputs.artifact_id }}":
        problems.append("download must bind producer artifact id")
    verify = run_text(spec, "layout")
    for needle in ("sha256sum -c SHA256SUMS", "app/build/outputs/apk/debug/app-debug.apk",
                   "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk",
                   "bash scripts/ui/recommend-cards.sh prepare",
                   "bash scripts/ui/recommend-cards.sh ${{ matrix.api }} ${{ matrix.shape }}"):
        if needle not in str(spec):
            problems.append("missing " + needle)
    uploads = uses_step(spec, "pair", "actions/upload-artifact@")
    if len(uploads) != 1 or uploads[0].get("with", {}).get("if-no-files-found") != "error":
        problems.append("pair upload contract")
    return problems


def check_settings(spec):
    problems = []
    if set(spec["jobs"]) != {"pair", "settings"}:
        problems.append("jobs")
    pair, settings = spec["jobs"]["pair"], spec["jobs"]["settings"]
    if settings.get("needs") != "pair":
        problems.append("settings must need pair")
    if "gradlew" in run_text(spec, "settings") or uses_step(spec, "settings", "actions/setup-java@"):
        problems.append("settings must not compile")
    matrix = settings.get("strategy", {}).get("matrix", {}).get("include", [])
    keys = {(x.get("api"), x.get("shape")) for x in matrix}
    if keys != {("19", "legacy-square"), ("21", "phone"), ("28", "round"), ("30", "square")}:
        problems.append("matrix changed")
    if str(pair.get("outputs", {}).get("artifact_id", "")).strip() == "":
        problems.append("missing artifact output")
    downloads = uses_step(spec, "settings", "actions/download-artifact@")
    if len(downloads) != 1 or downloads[0].get("with", {}).get("artifact-ids") != "${{ needs.pair.outputs.artifact_id }}":
        problems.append("download must bind producer artifact id")
    pair_run = run_text(spec, "pair")
    for needle in ("settings-baseline/app/build/outputs/apk/debug/app-debug.apk",
                   "app/build/outputs/apk/debug/app-debug.apk",
                   "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk",
                   "sha256sum baseline-debug.apk app-debug.apk app-debug-androidTest.apk > SHA256SUMS"):
        if needle not in pair_run:
            problems.append("pair missing " + needle)
    verify_run = run_text(spec, "settings")
    for needle in ("sha256sum -c SHA256SUMS",
                   "cp pair/baseline-debug.apk settings-baseline/app/build/outputs/apk/debug/app-debug.apk",
                   "cp pair/app-debug.apk app/build/outputs/apk/debug/app-debug.apk",
                   "cp pair/app-debug-androidTest.apk app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"):
        if needle not in verify_run:
            problems.append("stage missing " + needle)
    for text in (str(spec),):
        if "96639cf3d23511f7e0d00e52bd915c3e72e4b0ad" not in text:
            problems.append("baseline commit changed")
    returns = "bash scripts/ui/settings-acceptance.sh ${{ matrix.api }} ${{ matrix.shape }}" in str(spec)
    if not returns:
        problems.append("acceptance invocation missing")
    return problems


class BuildReuseContractTests(unittest.TestCase):
    def test_recommendation_contract(self):
        spec = load("recommend-card-layout.yml")
        self.assertEqual([], check_recommend(spec))

    def test_recommendation_negative_controls(self):
        spec = load("recommend-card-layout.yml")
        mutations = []
        s = load("recommend-card-layout.yml")
        s["jobs"]["layout"]["steps"].append({"run": "./gradlew :app:assembleDebug"})
        mutations.append(("consumer rebuild", s))
        s = load("recommend-card-layout.yml")
        s["jobs"]["layout"]["steps"] = [x for x in s["jobs"]["layout"]["steps"]
                                        if "download-artifact" not in str(x.get("uses", ""))]
        mutations.append(("no download", s))
        s = load("recommend-card-layout.yml")
        del s["jobs"]["layout"]["strategy"]["matrix"]["include"][1]
        mutations.append(("dropped API30", s))
        s = load("recommend-card-layout.yml")
        for step in s["jobs"]["layout"]["steps"]:
            if "sha256sum -c SHA256SUMS" in str(step.get("run", "")):
                step["run"] = step["run"].replace("sha256sum -c SHA256SUMS", "true")
        mutations.append(("skip hash verify", s))
        for name, mutated in mutations:
            with self.subTest(name=name):
                self.assertNotEqual([], check_recommend(mutated))

    def test_settings_contract(self):
        spec = load("settings-acceptance.yml")
        self.assertEqual([], check_settings(spec))

    def test_settings_negative_controls(self):
        mutations = []
        s = load("settings-acceptance.yml")
        s["jobs"]["settings"]["steps"].append({"run": "./gradlew :app:assembleDebug"})
        mutations.append(("consumer rebuild", s))
        s = load("settings-acceptance.yml")
        s["jobs"]["settings"]["steps"] = [x for x in s["jobs"]["settings"]["steps"]
                                          if "download-artifact" not in str(x.get("uses", ""))]
        mutations.append(("no download", s))
        s = load("settings-acceptance.yml")
        del s["jobs"]["settings"]["strategy"]["matrix"]["include"][2]
        mutations.append(("dropped API28", s))
        s = load("settings-acceptance.yml")
        for step in s["jobs"]["settings"]["steps"]:
            if "sha256sum -c SHA256SUMS" in str(step.get("run", "")):
                step["run"] = step["run"].replace("sha256sum -c SHA256SUMS", "true")
        mutations.append(("skip hash verify", s))
        for name, mutated in mutations:
            with self.subTest(name=name):
                self.assertNotEqual([], check_settings(mutated))


if __name__ == "__main__":
    unittest.main()

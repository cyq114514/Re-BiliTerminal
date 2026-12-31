import copy
from pathlib import Path
import tempfile
import unittest

import yaml

import validate_workflows as vw

ROOT = Path(__file__).resolve().parents[2]
WORKFLOWS = ("ci.yml", "release.yml", "deploy-site.yml", "release-authorized.yml")


def load_spec(name):
    return vw.load(ROOT / ".github" / "workflows" / name)


def validate_specs(overrides):
    with tempfile.TemporaryDirectory() as tmp:
        wf = Path(tmp) / ".github" / "workflows"
        wf.mkdir(parents=True)
        for name in WORKFLOWS:
            spec = overrides.get(name, load_spec(name))
            (wf / name).write_text(yaml.safe_dump(spec, sort_keys=False), encoding="utf-8")
        return vw.validate_paths(tmp)


def find_step(spec, job, needle):
    for step in spec["jobs"][job]["steps"]:
        if needle in str(step.get("run", "")) or needle in str(step.get("name", "")):
            return step
    raise AssertionError("step not found: " + needle)


class WorkflowSecurityTests(unittest.TestCase):
    def test_real_workflows_pass(self):
        self.assertEqual([], vw.validate_paths(ROOT))

    def test_ci_negative_matrix(self):
        cases = {}
        s = load_spec("ci.yml"); s["on"]["push"]["tags"] = ["v*"]; cases["push tag trigger"] = s
        s = load_spec("ci.yml"); s["on"]["workflow_dispatch"]["inputs"]["deploy_netlify"] = {"type": "boolean"}; cases["deploy input"] = s
        s = load_spec("ci.yml"); s["permissions"]["contents"] = "write"; cases["write permission"] = s
        s = load_spec("ci.yml"); s["jobs"]["test-apk"] = {"runs-on": "ubuntu-latest", "steps": []}; cases["test-apk job"] = s
        s = load_spec("ci.yml"); s["jobs"]["checks"]["steps"][0]["env"] = {"X": "${{ secrets.KEYSTORE_B64 }}"}; cases["secret in ci"] = s
        s = load_spec("ci.yml"); del s["jobs"]["checks"]["steps"][0]["with"]["persist-credentials"]; cases["checkout token persisted"] = s
        s = load_spec("ci.yml"); s["jobs"]["unit-test"]["steps"][-1]["continue-on-error"] = "true"; cases["continue-on-error"] = s
        s = load_spec("ci.yml"); s["jobs"]["checks"]["steps"][0]["env"] = {"X": "${{ github.token }}"}; cases["github token"] = s
        for name, spec in cases.items():
            with self.subTest(name=name):
                self.assertNotEqual([], validate_specs({"ci.yml": spec}))

    def test_release_negative_matrix(self):
        cases = {}
        s = load_spec("release.yml"); s["on"]["workflow_dispatch"] = {}; cases["manual dispatch trigger"] = s
        s = load_spec("release.yml"); s["on"]["push"]["tags"] = ["main"]; cases["wrong tag trigger"] = s
        s = load_spec("release.yml"); s["on"]["push"]["branches"] = ["main"]; cases["branch trigger"] = s
        s = load_spec("release.yml"); s["permissions"]["contents"] = "write"; cases["workflow write"] = s
        s = load_spec("release.yml"); find_step(s, "preflight", "release_gate.py")["env"]["KEYSTORE_B64"] = "${{ secrets.KEYSTORE_B64 }}"; cases["preflight secrets"] = s
        s = load_spec("release.yml"); find_step(s, "release", "已核验的 tag 提交")["with"]["ref"] = "${{ github.sha }}"; cases["release checkout ref"] = s
        s = load_spec("release.yml"); del find_step(s, "release", "校验 Release 签名与 versionCode")["run"]; cases["missing signature check"] = s
        s = load_spec("release.yml"); upload = next(x for x in s["jobs"]["release"]["steps"] if "upload-artifact" in str(x.get("uses", ""))); upload["with"]["retention-days"] = "7"; cases["long artifact retention"] = s
        s = load_spec("release.yml"); steps = s["jobs"]["release"]["steps"]; a = next(i for i, x in enumerate(steps) if "预解析 Release 依赖" in str(x.get("name", ""))); b = next(i for i, x in enumerate(steps) if "写入构建配置" in str(x.get("name", ""))); steps[a], steps[b] = steps[b], steps[a]; cases["secrets before dependencies"] = s
        s = load_spec("release.yml"); steps = s["jobs"]["release"]["steps"]; cleanup = next(x for x in steps if "清理临时凭据" in str(x.get("name", ""))); del cleanup["if"]; cases["cleanup not always"] = s
        s = load_spec("release.yml"); s["jobs"]["test-apk"] = {"runs-on": "ubuntu-latest", "steps": []}; cases["test-apk reintroduced"] = s
        s = load_spec("release.yml"); s["jobs"]["release"]["steps"][-1]["continue-on-error"] = "true"; cases["release continue-on-error"] = s
        for name, spec in cases.items():
            with self.subTest(name=name):
                self.assertNotEqual([], validate_specs({"release.yml": spec}))

    def test_deploy_negative_matrix(self):
        cases = {}
        s = load_spec("deploy-site.yml"); s["jobs"]["deploy-netlify"]["steps"][-1]["env"]["KEYSTORE_B64"] = "${{ secrets.KEYSTORE_B64 }}"; cases["signing secret in deploy"] = s
        s = load_spec("deploy-site.yml"); s["on"]["push"] = {"branches": ["main"]}; cases["push trigger"] = s
        s = load_spec("deploy-site.yml"); s["jobs"]["deploy-netlify"]["if"] = "github.repository == 'cyq114514/Re-BiliTerminal' && inputs.deploy_netlify == true"; cases["manual not main"] = s
        s = load_spec("deploy-site.yml"); s["jobs"]["deploy-netlify"]["if"] = "github.repository == 'cyq114514/Re-BiliTerminal' && github.event_name == 'workflow_run' && github.event.workflow_run.event == 'push' && startsWith(github.event.workflow_run.head_branch, 'v')"; cases["auto not bound to success"] = s
        s = load_spec("deploy-site.yml"); s["jobs"]["deploy-pages"]["permissions"] = {"contents": "read"}; cases["pages perms missing"] = s
        s = load_spec("deploy-site.yml"); s["jobs"]["deploy-netlify"]["permissions"] = {"contents": "write"}; cases["netlify write"] = s
        s = load_spec("deploy-site.yml"); steps = s["jobs"]["deploy-netlify"]["steps"]; install = next(x for x in steps if "npm install --global netlify-cli" in str(x.get("run", ""))); install["run"] += " && netlify deploy --prod"; cases["install+deploy merged"] = s
        s = load_spec("deploy-site.yml"); del s["jobs"]["deploy-netlify"]["steps"]; cases["no netlify steps"] = s
        for name, spec in cases.items():
            with self.subTest(name=name):
                self.assertNotEqual([], validate_specs({"deploy-site.yml": spec}))

    def test_authorized_negative_matrix(self):
        cases = {}
        s = load_spec("release-authorized.yml"); s["on"]["push"] = {"branches": ["main"]}; cases["push trigger"] = s
        s = load_spec("release-authorized.yml"); del s["on"]["workflow_dispatch"]["inputs"]["confirm_tag"]["required"]; cases["confirm optional"] = s
        s = load_spec("release-authorized.yml"); s["jobs"]["authorize"]["steps"][0]["env"] = {"X": "${{ secrets.KEYSTORE_B64 }}"}; cases["direct secret"] = s
        s = load_spec("release-authorized.yml"); s["jobs"]["authorize"]["permissions"] = {"contents": "write"}; cases["authorize write"] = s
        s = load_spec("release-authorized.yml"); del s["jobs"]["reissue"]["if"]; cases["reissue unconditional"] = s
        s = load_spec("release-authorized.yml"); del s["jobs"]["reissue"]["secrets"]; cases["reissue no inherit"] = s
        s = load_spec("release-authorized.yml"); s["jobs"]["reissue"]["permissions"] = {"contents": "read"}; cases["reissue read only"] = s
        s = load_spec("release-authorized.yml"); find_step(s, "rollback", "gh release edit")["run"] = find_step(s, "rollback", "gh release edit")["run"].replace(" --latest", ""); cases["rollback no --latest"] = s
        for name, spec in cases.items():
            with self.subTest(name=name):
                self.assertNotEqual([], validate_specs({"release-authorized.yml": spec}))


if __name__ == "__main__":
    unittest.main()

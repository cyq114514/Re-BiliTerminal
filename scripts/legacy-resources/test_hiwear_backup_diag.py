import unittest
from hiwear_backup_diag import classify

class HiwearBackupDiagnosticTest(unittest.TestCase):
    def test_whitelist_reason_and_exception_class_only(self):
        raw="""E/SettingsBackupUtil>exportToFile( 12): 设置导出失败>无法创建目录 /secret
E/SettingsBackupUtil>exportToFile( 12): 设置导出失败>目录不可写 /secret
E/SettingsBackupUtil>exportToFile( 12): 设置导出失败>java.io.FileNotFoundException: /secret
I/System.out( 12): SettingsBackupUtil>exportToFile: 设置导出失败>org.json.JSONException: hidden value
E/unrelated( 12): 设置导出失败>bad
E/SettingsBackupUtil>exportToFile( 12): export success secret
"""
        self.assertEqual(classify(raw),["directory-create-failed","directory-not-writable",
                                      "exception=java.io.FileNotFoundException","exception=org.json.JSONException"])
        self.assertEqual(classify("unrelated secret"),["no-matching-export-error"])
        self.assertEqual(classify("E/SettingsBackupUtil>exportToFile( 12): 设置导出失败>java.lang.Exception: omitted"),
                         ["exception=java.lang.Exception"])
        self.assertEqual(classify("E/SettingsBackupUtil>exportToFile( 5): 设置导出失败>unknown confidential message"),
                         ["other-export-error"])

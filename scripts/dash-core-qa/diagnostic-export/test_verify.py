import unittest
from verify import verify
A="a"*64; B="b"*64
RAW=(
 "DASH_EXPORT_STAGE SETTINGS actual=true indexed=true parallel=false diagnostics=true\n"
 "DASH_EXPORT_STAGE EARLY_NATIVE_STOP sameCore=true rendered=true bothTracks=true\n"
 "DASH_EXPORT_STAGE CHOOSER_READY exactOwner=true exactRecipient=true immutable=true\n"
 "DASH_EXPORT_STAGE CHOOSER_TOUCH actual=true method=UiAutomation down=true up=true\n"
 f"DASH_EXPORT_STAGE CHOOSER actual=true selectedBytes=100 selectedSha={A} laterSha={B}\n"
 "DASH_EXPORT_STAGE RECEIVER_BEFORE_FINISH exactBytes=true exactDigest=true readonly=true distinctUid=true\n"
 "INSTRUMENTATION_RESULT: stream=\n"
 f"DASH_EXPORT_APP_RECEIPT selectedBytes=100 selectedSha={A} laterSha={B}\n"
 "INSTRUMENTATION_CODE: -1\n"
)
RECEIPT=f"PASS bytes=100 sha256={A} readonly=true distinctUid=true\n"
class VerifyTest(unittest.TestCase):
    def test_host_parser_positive(self):
        self.assertIn("PASS DASH-DIAGNOSTIC-EXPORT",verify(RAW,RECEIPT,0))
    def test_host_parser_negatives(self):
        cases=[
            (RAW,RECEIPT,124),(RAW,"",0),(RAW,RECEIPT*2,0),
            (RAW,RECEIPT.replace("readonly=true","readonly=false"),0),
            (RAW,RECEIPT.replace("distinctUid=true","distinctUid=false"),0),
            (RAW,RECEIPT.replace(A,B),0),(RAW,RECEIPT.replace("bytes=100","bytes=99"),0),
            (RAW.replace(B,A),RECEIPT,0),(RAW.replace("selectedBytes=100","selectedBytes=262145"),RECEIPT,0),
            (RAW.replace("INSTRUMENTATION_CODE: -1","INSTRUMENTATION_CODE: 0"),RECEIPT,0),
            (RAW+"INSTRUMENTATION_CODE: -1\n",RECEIPT,0),
            (RAW.replace("EARLY_NATIVE_STOP","EARLY_COMPLETION_NOT_REPRODUCED"),RECEIPT,0),
            (RAW.replace("CHOOSER actual=true","CHOOSER actual=false"),RECEIPT,0),
            (RAW.replace("method=UiAutomation","method=Instrumentation"),RECEIPT,0),
            (RAW.replace("DASH_EXPORT_STAGE RECEIVER_BEFORE_FINISH exactBytes=true exactDigest=true readonly=true distinctUid=true\n",""),RECEIPT,0),
            (RAW.replace("RECEIVER_BEFORE_FINISH exactBytes=true","RECEIVER_BEFORE_FINISH exactBytes=false"),RECEIPT,0),
            (RAW.replace("DASH_EXPORT_STAGE RECEIVER_BEFORE_FINISH exactBytes=true exactDigest=true readonly=true distinctUid=true\n",
                 "DASH_EXPORT_STAGE RECEIVER_BEFORE_FINISH exactBytes=true exactDigest=true readonly=true distinctUid=true\n"*2),RECEIPT,0),
            (RAW.replace("DASH_EXPORT_STAGE RECEIVER_BEFORE_FINISH exactBytes=true exactDigest=true readonly=true distinctUid=true\n","")
                 .replace("INSTRUMENTATION_CODE: -1","DASH_EXPORT_STAGE RECEIVER_BEFORE_FINISH exactBytes=true exactDigest=true readonly=true distinctUid=true\nINSTRUMENTATION_CODE: -1"),RECEIPT,0),
            (RAW.replace("down=true up=true","down=true up=false"),RECEIPT,0),
            (RAW.replace("exactRecipient=true","exactRecipient=false"),RECEIPT,0),
            (RAW.replace("DASH_EXPORT_STAGE CHOOSER_READY exactOwner=true exactRecipient=true immutable=true\n",""),RECEIPT,0),
            (RAW.replace("DASH_EXPORT_STAGE CHOOSER_TOUCH actual=true method=UiAutomation down=true up=true\n",""),RECEIPT,0),
            (RAW.replace("DASH_EXPORT_STAGE CHOOSER_TOUCH actual=true method=UiAutomation down=true up=true\n",
                "DASH_EXPORT_STAGE CHOOSER_TOUCH actual=true method=UiAutomation down=true up=true\n"*2),RECEIPT,0),
            (RAW.replace("DASH_EXPORT_STAGE CHOOSER_READY exactOwner=true exactRecipient=true immutable=true\n"
                "DASH_EXPORT_STAGE CHOOSER_TOUCH actual=true method=UiAutomation down=true up=true\n",
                "DASH_EXPORT_STAGE CHOOSER_TOUCH actual=true method=UiAutomation down=true up=true\n"
                "DASH_EXPORT_STAGE CHOOSER_READY exactOwner=true exactRecipient=true immutable=true\n"),RECEIPT,0),
            ("FAIL: AssertionError\n"+RAW,RECEIPT,0),
            (RAW.replace("INSTRUMENTATION_RESULT: stream=","INSTRUMENTATION_STATUS: stream="),RECEIPT,0),
            (RAW.replace("INSTRUMENTATION_RESULT: stream=\n","").replace("INSTRUMENTATION_CODE: -1","INSTRUMENTATION_RESULT: stream=\nINSTRUMENTATION_CODE: -1"),RECEIPT,0),
        ]
        for i,(app,recv,rc) in enumerate(cases):
            with self.subTest(i=i):
                with self.assertRaises(ValueError):verify(app,recv,rc)

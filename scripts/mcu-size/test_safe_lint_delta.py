from pathlib import Path
from tempfile import TemporaryDirectory
from xml.etree import ElementTree as ET
import json,unittest
from safe_lint_delta import run

class SafeDelta(unittest.TestCase):
    def test_keeps_actual_diff_but_no_message_source_or_external_path(self):
        with TemporaryDirectory() as tmp:
            t=Path(tmp)
            for side in ['base','candidate']:
                rt=ET.Element('issues',format='6',by='lint 8.10.0')
                for k,path in [('RuleA',str(t/'code/app/src/Sample.java')),('RuleB','/other/private/name.bin')]:
                    msg='never-output-'+side
                    issue=ET.SubElement(rt,'issue',id=k,message=msg,severity='Warning',errorLine1='never-source-line')
                    ET.SubElement(issue,'location',file=path,line='11')
                ET.ElementTree(rt).write(t/(side+'.xml'))
                (t/(side+'.root')).write_text(str(t/'code'))
            receipt=t/'receipt';run(t,receipt)
            s=receipt.read_text();r=json.loads(s)
            for banned in ['never-output','never-source','other/private',tmp]:
                self.assertNotIn(banned,s)
            self.assertEqual(len(r['added']),2)
            self.assertEqual(len(r['removed']),2)
            loc=[x['locations'][0][0] for x in r['added']]
            self.assertEqual({x['path'] for x in loc},{'app/src/Sample.java','<external-or-unlisted>'})
            self.assertEqual({x['line'] for x in loc},{11})

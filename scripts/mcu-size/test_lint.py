import hashlib, json, tempfile, unittest, xml.etree.ElementTree as ET
from pathlib import Path
from compare_lint import read_report, compare


class LintGuards(unittest.TestCase):
    def setUp(self):
        self.t = tempfile.TemporaryDirectory()
        self.base, self.head = (Path(self.t.name)/n for n in ('base.xml','candidate.xml'))
        self.data(self.base,range(28),['preexisting'])
        self.data(self.head,[],['preexisting'])
        self.expected=read_report(self.base)[1]['error']

    def tearDown(self):
        self.t.cleanup()

    def data(self,path,errors,warnings):
        r=ET.Element('issues',{'format':'6','by':'lint 8.10.0'})
        for sev,key,items in [('Error','RestrictedApi',errors),('Warning','UnusedResources',warnings)]:
            for item in items:
                issue=ET.SubElement(r,'issue',severity=sev,id=key,message=str(item))
                ET.SubElement(issue,'location',file='app/src/example.java',line='21')
        ET.ElementTree(r).write(path,encoding='utf-8')

    def test_removed_only(self):
        self.assertEqual(28,compare(self.base,self.head,[1,0],self.expected)['reviewed_baseline_errors'])

    def test_public_inventory_uses_hashed_keys_and_keeps_multiplicity(self):
        self.data(self.base,range(28),['preexisting','preexisting'])
        report, counters = read_report(self.base)
        self.assertEqual(sum(report['signatures']['warning'].values()),2)
        self.assertEqual(len(report['signatures']['warning']),1)
        self.assertEqual(dict(counters['error']),report['signatures']['error'])
        self.assertTrue(all(len(h)==64 and int(h,16)>=0 for b in report['signatures'].values() for h in b))
        self.assertNotIn('preexisting',json.dumps(report))
        self.assertNotIn('example.java',json.dumps(report))

    def test_nontarget_signatures_fail_even_when_counts_match(self):
        self.data(self.base,list(range(27))+[29],['preexisting'])
        with self.assertRaises(ValueError): compare(self.base,self.head,[1,0],self.expected)

    def test_fails_open_or_partial(self):
        for e,w,exits in (([],['preexisting'],[0,0]),([],['preexisting'],[1,1]),([],
                    ['replacement'],[1,0]),([1],['preexisting'],[1,0]),([],[],[1,0])):
            self.data(self.head,e,w)
            with self.subTest(e=e,w=w,exits=exits),self.assertRaises(ValueError):
                compare(self.base,self.head,exits,self.expected)

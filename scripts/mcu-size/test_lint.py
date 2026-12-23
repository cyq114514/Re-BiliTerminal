import hashlib, json, tempfile, unittest, xml.etree.ElementTree as ET
from pathlib import Path
from compare_lint import read_report, compare
ROOT="/controlled/checkout"
ROOTS=[ROOT,ROOT]


class LintGuards(unittest.TestCase):
    def setUp(self):
        self.t = tempfile.TemporaryDirectory()
        self.base, self.head = (Path(self.t.name)/n for n in ('base.xml','candidate.xml'))
        self.data(self.base,range(28),['preexisting'])
        self.data(self.head,[],['preexisting'])
        self.expected=read_report(self.base,ROOT)[1]['error']

    def tearDown(self):
        self.t.cleanup()

    def data(self,path,errors,warnings):
        r=ET.Element('issues',{'format':'6','by':'lint 8.10.0'})
        for sev,key,items in [('Error','RestrictedApi',errors),('Warning','UnusedResources',warnings)]:
            for item in items:
                issue=ET.SubElement(r,'issue',severity=sev,id=key,message=str(item))
                ET.SubElement(issue,'location',file=ROOT+'/app/src/example.java',line='21')
        ET.ElementTree(r).write(path,encoding='utf-8')

    def test_removed_only(self):
        self.assertEqual(28,compare(self.base,self.head,[1,0],self.expected,ROOTS)['reviewed_baseline_errors'])

    def test_public_inventory_uses_hashed_keys_and_keeps_multiplicity(self):
        self.data(self.base,range(28),['preexisting','preexisting'])
        report, counters = read_report(self.base,ROOT)
        self.assertEqual(sum(report['signatures']['warning'].values()),2)
        self.assertEqual(len(report['signatures']['warning']),1)
        self.assertEqual(dict(counters['error']),report['signatures']['error'])
        self.assertTrue(all(len(h)==64 and int(h,16)>=0 for b in report['signatures'].values() for h in b))
        self.assertNotIn('preexisting',json.dumps(report))
        self.assertNotIn('example.java',json.dumps(report))

    def test_only_known_checkout_prefix_is_ignored(self):
        alternate=Path(self.t.name)/'alt.xml'
        target='/tmp/other/run/product'
        alternate.write_bytes(self.base.read_bytes().replace(ROOT.encode(),target.encode()))
        first=read_report(self.base,ROOT)[1]
        self.assertEqual(first,read_report(alternate,target)[1])
        self.assertNotEqual(first,read_report(alternate,ROOT)[1])
        for source in ['/other/checkout/app/src/example.java',
                       ROOT+'-shadow/app/src/example.java',
                       ROOT+'/different/app/src/example.java']:
            alternate.write_bytes(self.base.read_bytes().replace((ROOT+'/app/src/example.java').encode(),source.encode()))
            self.assertNotEqual(first,read_report(alternate,ROOT)[1])
        for bad in [ROOT+'/../elsewhere.java',ROOT+'//a.java','app/src/example.java',ROOT,'C:/app.java']:
            alternate.write_bytes(self.base.read_bytes().replace((ROOT+'/app/src/example.java').encode(),bad.encode()))
            with self.assertRaises(ValueError): read_report(alternate,ROOT)

    def test_diagnostic_survives_failure_without_publishing_raw_lines(self):
        r=ET.parse(self.base)
        issue=r.find('issue')
        issue.set('errorLine1','different source statement')
        r.write(self.base,encoding='utf-8')
        report=Path(self.t.name)/'inventory.json'
        with self.assertRaises(ValueError): compare(self.base,self.head,[1,0],self.expected,ROOTS,report)
        data=report.read_text()
        self.assertNotIn(ROOT,data)
        self.assertNotIn('different source statement',data)
        a=json.loads(data)
        self.assertNotEqual(a['required_baseline_errors'],a['baseline']['signatures']['error'])
        self.assertEqual(28,sum(a['baseline']['signatures']['error'].values()))

    def test_each_location_and_exact_multiplicity_remain_distinct(self):
        r=ET.parse(self.base)
        issue=r.find('issue')
        ET.SubElement(issue,'location',file='/external/gradle/same.java',line='2')
        r.write(self.base,encoding='utf-8')
        a=read_report(self.base,ROOT)[1]
        self.assertNotEqual(self.expected,a['error'])
        issue.findall('location')[1].set('file','/another/gradle/same.java')
        r.write(self.base,encoding='utf-8')
        self.assertNotEqual(a,read_report(self.base,ROOT)[1])
        self.data(self.base,list(range(27))+[26],['preexisting'])
        with self.assertRaises(ValueError): compare(self.base,self.head,[1,0],self.expected,ROOTS)
    def test_nontarget_signatures_fail_even_when_counts_match(self):
        self.data(self.base,list(range(27))+[29],['preexisting'])
        with self.assertRaises(ValueError): compare(self.base,self.head,[1,0],self.expected,ROOTS)

    def test_fails_open_or_partial(self):
        for e,w,exits in (([],['preexisting'],[0,0]),([],['preexisting'],[1,1]),([],
                    ['replacement'],[1,0]),([1],['preexisting'],[1,0]),([],[],[1,0])):
            self.data(self.head,e,w)
            with self.subTest(e=e,w=w,exits=exits),self.assertRaises(ValueError):
                compare(self.base,self.head,exits,self.expected,ROOTS)

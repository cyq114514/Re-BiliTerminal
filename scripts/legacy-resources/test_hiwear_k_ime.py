"""Compile exact pure route, physical key and role contracts; not Android acceptance."""
import re
import subprocess
import tempfile
import unittest
from pathlib import Path
SRC=Path(__file__).resolve().parents[2]/"app/src/androidTest/java/com/RobinNotBad/BiliClient/hiwear"

def span(source,start,end):
    return source.split(start,1)[1].split(end,1)[0].split("\n",1)[1]

def java(name,source):
    with tempfile.TemporaryDirectory() as t:
        p=Path(t)/(name+".java");p.write_text(source)
        subprocess.run(["java",str(p)],check=True,timeout=30)

class ImeKTest(unittest.TestCase):
    def test_actual_exact_inventory_and_unrelated_settings_negative(self):
        s=(SRC/"HiwearFixtureImeRoute.java").read_text()
        method=span(s,"// BEGIN IME INVENTORY CONTRACT","// END IME INVENTORY CONTRACT")
        component=re.search(r'private static final String COMPONENT=.*?;',s).group()
        helper=s[s.index("    private static void require("):s.index("    private static boolean isStock(")]
        java("ImeInventory",r"""import java.util.*;
        class ImeInventory {
          COMPONENT
          static final String FIXTURE="com.example.test/com.example.HiwearFixture";
          static final String OLD="com.google.android.inputmethod.latin/.LatinIME";
          static final String OTHER="com.android.inputmethod.latin/.LatinIME";
          static final String FOREIGN="org.example.other/.ForeignIme";
          HELPER
          METHOD
          static void bad(Runnable r){boolean f=false;try{r.run();}catch(AssertionError e){f=true;}require(f,"unexpected acceptance");}
          public static void main(String[] args){
            String all=OLD+"\n"+FIXTURE+"\n"+OTHER;
            Snapshot original=new Snapshot(all,OLD,OLD,OLD+";12","12");
            Snapshot active=new Snapshot(all,OLD+"\n"+FIXTURE,FIXTURE,OLD+";12:"+FIXTURE,"-1");
            require(original.active(active),"actual fixture selected");
            require(!original.same(active),"active isn't restored");
            require(original.same(new Snapshot(all,OLD,OLD,OLD+";12","12")),"exact restoration");
            require(!original.same(new Snapshot(all,OLD,OLD,OLD+";13","13")),"subtype mismatch");
            require(!original.permittedChange(new Snapshot(all,OLD+"\n"+FIXTURE,FIXTURE,OLD+";13:"+FIXTURE,"-1")),"foreign enabled subtype changed");
            require(!original.permittedChange(new Snapshot(all,FIXTURE,FIXTURE,FIXTURE,"-1")),"original disabled");
            require(!original.permittedChange(new Snapshot(all,OLD+"\n"+OTHER,OTHER,OLD+";12:"+OTHER,"-1")),"foreign selected");
            require(!original.permittedChange(new Snapshot(all+"\n"+FOREIGN,OLD,OLD,OLD+";12","12")),"foreign installed");
            bad(()->new Snapshot(all,OLD,OLD,OLD+":","12"));
            bad(()->new Snapshot(all,OLD,OLD,OLD+";abc","12"));
            bad(()->new Snapshot(all,OLD,OLD,OLD,"1;evil"));
            bad(()->new Snapshot(all,OLD+"\n"+OLD,OLD,OLD,"12"));
            bad(()->new Snapshot(all,OLD,FOREIGN,OLD,"12"));
            bad(()->new Snapshot(all,OLD,OLD,FIXTURE,"12"));
            require(componentToken(OLD).equals(OLD),"Runtime.exec receives raw exact component token");
            bad(()->componentToken("'"+OLD+"'"));
            bad(()->componentToken(OLD+" --user 10"));
            bad(()->componentToken(OLD+";echo"));
            bad(()->componentToken(OLD+"\n"));
            String actual=componentToken(FIXTURE);
            require(actual.equals(FIXTURE)&&!("'"+FIXTURE+"'").equals(actual),"old literal quote must not match actual fixture");
          }
        }""".replace("COMPONENT\n",component+"\n").replace("HELPER",helper).replace("METHOD",method))

    def test_physical_safe_point_and_foreign_active_or_unknown_registry(self):
        method=span((SRC/"HiwearFixtureImeRoute.java").read_text(),"// BEGIN IME POINTER GATE","// END IME POINTER GATE")
        java("ImePointer", """class ImePointer{
         METHOD
         static void need(boolean b){if(!b)throw new AssertionError();}
         public static void main(String[] args){
          need(physicalPoint(384,384,192,310,true)&&physicalPoint(384,384,5,5,false));
          need(!physicalPoint(384,384,5,5,true)&&!physicalPoint(384,384,192,383,true));
          need(exactFixturePath(true,true,1,true,false,false));
          need(!exactFixturePath(false,true,1,true,false,false));
          need(!exactFixturePath(true,false,1,true,false,false));
          need(!exactFixturePath(true,true,2,true,false,false));
          need(!exactFixturePath(true,true,1,false,false,false));
          need(!exactFixturePath(true,true,1,true,true,false));
          need(!exactFixturePath(true,true,1,true,false,true));
         }
        }""".replace("METHOD",method))

    def test_exact_roles_and_no_direct_assignment_for_fixture_route(self):
        s=(SRC/"HiwearFixtureImeService.java").read_text()
        method=span(s,"// BEGIN SYNTHETIC IME ROLE","// END SYNTHETIC IME ROLE")
        java("ImeRole","""class ImeRole{
          static class InputType{static final int TYPE_MASK_CLASS=15,TYPE_MASK_VARIATION=4080,TYPE_CLASS_TEXT=1,
            TYPE_TEXT_VARIATION_NORMAL=0,TYPE_TEXT_VARIATION_PASSWORD=128;}
          static final String IDENTITY="fixture",PASSWORD="sample",CODE="123456";
          METHOD
          static void need(boolean b){if(!b)throw new AssertionError();}
          public static void main(String[] args){
            need("fixture".equals(roleValue("hiwear_login_name",1)));
            need("sample".equals(roleValue("hiwear_login_password",129)));
            need("123456".equals(roleValue("hiwear_otp",129)));
            need(roleValue("hiwear_otp",1)==null&&roleValue("hiwear_login_name",129)==null);
            need(roleValue("hiwear_login_password",2)==null&&roleValue("rotary_sensitivity_detail_input",1)==null);
            need(roleValue("hiwear_login_name",33)==null&&roleValue(null,1)==null);
          }
        }""".replace("METHOD",method))
        ui=(SRC/"HiwearAccountUiContract.java").read_text()
        self.assertIn("if(fixtureIme!=null)fixtureIme.commit",ui)
        self.assertIn("if(fixtureIme==null)visual.assignSyntheticAfterWearHide",ui)
        self.assertIn("if(fixtureIme!=null)fixtureIme.restore()",ui)
        self.assertIn("if(fixtureIme!=null)require(fixtureIme.complete()",ui)
        self.assertNotIn("getExtractedText",s);self.assertNotIn("performEditorAction",s)

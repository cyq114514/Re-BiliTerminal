"""Exercise the exact viewport code against only KitKat-compatible View operations."""
from pathlib import Path
import subprocess
import tempfile
import unittest


class StorageConfirmationTest(unittest.TestCase):
    def test_padded_clip_never_expands_and_probe_rethrows(self):
        base = Path(__file__).resolve().parents[2]
        source = (base / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/LegacyResourcesAcceptance.java").read_text()
        self.assertNotIn(".getClipToPadding(", source)
        self.assertIn("clipConfirmationBody(scrolling, out.viewport);", source)
        methods = source.split("// BEGIN STORAGE CONFIRMATION VIEWPORT")[1].split(
            "private StorageConfirmTarget confirmationTarget")[0]
        program = """class KitKat {
            static class View {
                void getLocationOnScreen(int[] xy){xy[0]=20;xy[1]=30;}
                int getPaddingLeft(){return 3;}
                int getPaddingRight(){return 5;}
                int getPaddingTop(){return 4;}
                int getPaddingBottom(){return 6;}
                int getWidth(){return 100;}
                int getHeight(){return 60;}
            }
            static class android {static class graphics {static class Rect {
                int l=0,t=0,r=240,b=240;
                boolean intersect(int x,int y,int right,int bottom){
                    if(r<=x||b<=y||l>=right||t>=bottom)return false;
                    l=Math.max(l,x); t=Math.max(t,y); r=Math.min(r,right); b=Math.min(b,bottom);
                    return true;
                }
                void setEmpty(){l=t=r=b=0;}
            }}}
            static class Runner {
                void runOnMainSync(Runnable r){
                    try{r.run();}catch(Throwable t){throw new AssertionError("escaped probe",t);}
                }
            }
            Runner runner = new Runner();
        """ + methods + """
            public static void main(String[] args){
                android.graphics.Rect v=new android.graphics.Rect();
                v.t=50; clipConfirmationBody(new View(),v);
                if(v.l!=23||v.t!=50||v.r!=115||v.b!=84)throw new AssertionError();
                v.l=116; v.r=120; clipConfirmationBody(new View(),v);
                if(v.l!=0||v.r!=0||v.t!=0||v.b!=0)throw new AssertionError();
                KitKat kit=new KitKat();
                kit.inspectConfirmation(()->{});
                Error error=new NoSuchMethodError();
                try{kit.inspectConfirmation(()->{throw error;});throw new AssertionError();}
                catch(Error e){if(e!=error)throw e;}
                RuntimeException problem=new IllegalStateException();
                try{kit.inspectConfirmation(()->{throw problem;});throw new AssertionError();}
                catch(RuntimeException t){if(t!=problem)throw t;}
            }
        }"""
        with tempfile.TemporaryDirectory() as folder:
            file = Path(folder) / "KitKat.java"
            file.write_text(program)
            subprocess.run(["java", str(file)], check=True, timeout=30)

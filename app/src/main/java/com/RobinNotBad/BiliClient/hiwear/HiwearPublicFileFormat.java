package com.RobinNotBad.BiliClient.hiwear;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.FileInputStream;
import java.io.RandomAccessFile;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** External file names are hints, not positive evidence of the response type.
 * Bounded format sanity before committing to the existing private history. No extraction,
 * decoding of media content, opening, or claim that this determines file authenticity. */
final class HiwearPublicFileFormat {
    private HiwearPublicFileFormat() {}

    interface Check { void check() throws IOException; }
    static void verify(File file, String mime, String name, Check check) throws IOException {
        check.check();
        try {
            verifyFormat(file, mime, name, check);
        } catch (RuntimeException malformed) {
            // ZIP directory/string decoding errors are input failures, not an abandoned
            // foreground operation. Do not include paths or parser internals in the receipt.
            throw invalid();
        }
        check.check();
    }

    private static void verifyFormat(File file, String mime, String name, Check check) throws IOException {
        String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.US);
        String[] allowed;
        switch (ext) {
            case "png": allowed = types("image/png"); break;
            case "jpg": case "jpeg": allowed = types("image/jpeg"); break;
            case "gif": allowed = types("image/gif"); break;
            case "webp": allowed = types("image/webp"); break;
            case "bmp": allowed = types("image/bmp", "image/x-ms-bmp"); break;
            case "pdf": allowed = types("application/pdf"); break;
            case "zip": allowed = types("application/zip", "application/x-zip-compressed"); break;
            case "apk": allowed = types("application/vnd.android.package-archive", "application/zip"); break;
            case "apks": case "xapk": allowed = types("application/zip", "application/vnd.android.package-archive"); break;
            case "epub": allowed = types("application/epub+zip", "application/zip"); break;
            case "docx": allowed = types("application/vnd.openxmlformats-officedocument.wordprocessingml.document","application/zip"); break;
            case "xlsx": allowed = types("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet","application/zip"); break;
            case "pptx": allowed = types("application/vnd.openxmlformats-officedocument.presentationml.presentation","application/zip"); break;
            case "doc": allowed = types("application/msword","application/x-ole-storage"); break;
            case "xls": allowed = types("application/vnd.ms-excel","application/x-ole-storage"); break;
            case "ppt": allowed = types("application/vnd.ms-powerpoint","application/x-ole-storage"); break;
            case "7z": allowed = types("application/x-7z-compressed"); break;
            case "rar": allowed = types("application/vnd.rar", "application/x-rar-compressed"); break;
            case "gz": allowed = types("application/gzip","application/x-gzip"); break;
            case "tar": allowed = types("application/x-tar"); break;
            case "txt": allowed = types("text/plain"); break;
            case "md": allowed = types("text/markdown","text/plain"); break;
            case "mp3": allowed = types("audio/mpeg","audio/mp3"); break;
            case "wav": allowed = types("audio/wav","audio/wave","audio/x-wav"); break;
            case "flac": allowed = types("audio/flac","audio/x-flac"); break;
            case "mp4": allowed = types("video/mp4","application/mp4"); break;
            case "mkv": allowed = types("video/x-matroska"); break;
            case "webm": allowed = types("video/webm","audio/webm"); break;
            default: throw invalid();
        }
        boolean typed = "application/octet-stream".equals(mime); // transfer already requires attachment disposition
        for (String value : allowed) typed |= value.equals(mime);
        if (!typed) throw invalid();
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            byte[] bytes = new byte[(int)Math.min(4096, raf.length())];
            raf.readFully(bytes);
            boolean valid;
            switch (ext) {
                case "png": valid=at(bytes,0,137,80,78,71,13,10,26,10); break;
                case "jpg": case "jpeg": valid=at(bytes,0,255,216,255); break;
                case "gif": valid=at(bytes,0,71,73,70,56,55,97)||at(bytes,0,71,73,70,56,57,97); break;
                case "webp": valid=at(bytes,0,82,73,70,70)&&at(bytes,8,87,69,66,80); break;
                case "bmp": valid=bytes.length>=26 && at(bytes,0,66,77) && little(bytes,2,4)==raf.length(); break;
                case "pdf": valid=at(bytes,0,37,80,68,70,45); break;
                case "zip": case "apk": case "apks": case "xapk": case "epub":
                case "docx": case "xlsx": case "pptx":
                    valid=zip(file,raf,ext,bytes); break;
                case "doc": case "xls": case "ppt":
                    // OLE identifies the common container, not whether it holds the stated application.
                    // Reject generic OLE MIME to avoid mislabelling different legacy Office types.
                    valid=!mime.equals("application/x-ole-storage") && !mime.equals("application/octet-stream")
                            && bytes.length>=512 && at(bytes,0,208,207,17,224,161,177,26,225); break;
                case "7z": valid=bytes.length>=32 && at(bytes,0,55,122,188,175,39,28); break;
                case "rar": valid=at(bytes,0,82,97,114,33,26,7,0)||at(bytes,0,82,97,114,33,26,7,1,0); break;
                case "gz": valid=raf.length()>=18 && at(bytes,0,31,139,8); break;
                case "tar": valid=bytes.length>=512 && at(bytes,257,117,115,116,97,114); break;
                case "txt": case "md": valid=text(file,check); break;
                case "mp3": valid=mp3(raf,bytes); break;
                case "wav": valid=bytes.length>=44 && at(bytes,0,82,73,70,70)
                        && at(bytes,8,87,65,86,69) && little(bytes,4,4)+8==raf.length(); break;
                case "flac": valid=bytes.length>=42 && at(bytes,0,102,76,97,67)
                        && (bytes[4]&127)==0 && at(bytes,5,0,0,34); break;
                case "mp4": valid=bytes.length>=16 && at(bytes,4,102,116,121,112)
                        && big(bytes,0,4)>=16 && big(bytes,0,4)<=raf.length(); break;
                case "mkv": case "webm": valid=ebml(bytes,ext.equals("webm")?"webm":"matroska"); break;
                default: valid=false;
            }
            if (!valid) throw invalid();
        }
        check.check();
    }

    private static String[] types(String... types) { return types; }
    private static IOException invalid() { return new IOException("公开文件的类型或格式不符"); }

    private static boolean at(byte[] bytes,int offset,int... expected) {
        if (offset<0 || offset+expected.length>bytes.length) return false;
        for (int i=0;i<expected.length;i++) if ((bytes[offset+i]&255)!=expected[i]) return false;
        return true;
    }
    private static long little(byte[] bytes,int start,int count) {
        long result=0;
        for (int i=count-1;i>=0;i--) result=(result<<8)+(bytes[start+i]&255);
        return result;
    }
    private static long big(byte[] bytes,int start,int count) {
        long result=0;
        for (int i=0;i<count;i++) result=(result<<8)+(bytes[start+i]&255);
        return result;
    }

    private static boolean text(File file, Check check) throws IOException {
        try (InputStreamReader reader = new InputStreamReader(new FileInputStream(file),
                StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT))) {
            char[] buffer = new char[4096]; int n;
            while ((n=reader.read(buffer))!=-1) {
                check.check();
                for (int i=0;i<n;i++) {
                    char c=buffer[i];
                    if (Character.isISOControl(c) && c!='\r' && c!='\n' && c!='\t') return false;
                }
            }
            return true;
        }
    }

    private static boolean mp3(RandomAccessFile raf, byte[] header) throws IOException {
        if (header.length<4) return false;
        byte[] frame=header;
        if (header.length>=10 && at(header,0,73,68,51)) {
            int version=header[3]&255;
            if (version<2 || version>4 || (header[4]&255)==255) return false;
            long size=0;
            for (int i=6;i<10;i++) {
                int b=header[i]&255;
                if (b>=128) return false;
                size=(size<<7)+b;
            }
            long pos=10+size+(version==4 && (header[5]&16)!=0 ? 10:0);
            if (pos+4>raf.length()) return false;
            raf.seek(pos); frame=new byte[4]; raf.readFully(frame);
        }
        int b1=frame[1]&255,b2=frame[2]&255;
        return (frame[0]&255)==255 && (b1&224)==224 && (b1&24)!=8
                && (b1&6)!=0 && (b2&240)!=0 && (b2&240)!=240 && (b2&12)!=12;
    }

    private static boolean ebml(byte[] header,String docType) {
        if (!at(header,0,26,69,223,163)) return false;
        // EBML DocType element ID 0x4282 and single-byte size. Bound our scan
        // to the actual top-level EBML header; do not parse or fetch media payloads.
        if (header.length<5) return false;
        int first=header[4]&255, width=1, mask=128;
        while(width<=8 && (first&mask)==0) {width++;mask>>=1;}
        if(width>8 || header.length<4+width) return false;
        long length=first&(mask-1);
        for(int i=1;i<width;i++) length=length*256+(header[4+i]&255);
        if(length>header.length-4-width) return false;
        byte[] name=docType.getBytes(StandardCharsets.US_ASCII);
        for(int i=4+width;i+3+name.length<=4+width+length;i++){
            if(!at(header,i,66,130,128+name.length))continue;
            boolean same=true;
            for(int j=0;j<name.length;j++)same &= header[i+3+j]==name[j];
            if(same)return true;
        }
        return false;
    }

    private static boolean zip(File file,RandomAccessFile raf,String ext,byte[] start) throws IOException {
        if(!at(start,0,80,75,3,4) && !at(start,0,80,75,5,6)) return false;
        // At most one ordinary ZIP directory; cap record count and directory size
        // before opening ZipFile to keep untrusted archives bounded on small watches.
        long size=raf.length();
        if(size<22)return false;
        byte[] tail=new byte[(int)Math.min(size,65557L)];
        raf.seek(size-tail.length); raf.readFully(tail);
        int e=-1;
        for(int i=tail.length-22;i>=0;i--) {
            if(at(tail,i,80,75,5,6) && i+22+little(tail,i+20,2)==tail.length){e=i;break;}
        }
        if(e<0 || little(tail,e+4,2)!=0 || little(tail,e+6,2)!=0)return false;
        long count=little(tail,e+10,2), directory=little(tail,e+12,4), offset=little(tail,e+16,4);
        if(count!=little(tail,e+8,2)||count>4096||directory>4*1024*1024L
                ||offset+directory!=size-tail.length+e)return false;
        try(ZipFile zip=new ZipFile(file)){
            if(zip.size()!=count)return false;
            if(ext.equals("zip"))return true;
            if(ext.equals("apk"))return contains(zip,"AndroidManifest.xml");
            if(ext.equals("apks")||ext.equals("xapk")){
                boolean apk=false;
                java.util.Enumeration<? extends ZipEntry> entries=zip.entries();
                while(entries.hasMoreElements()){
                    ZipEntry entry=entries.nextElement();
                    if(!entry.isDirectory() && entry.getName().endsWith(".apk") && entry.getSize()>0)apk=true;
                }
                return apk && contains(zip,ext.equals("apks")?"toc.pb":"manifest.json");
            }
            if(ext.equals("epub")){
                ZipEntry entry=zip.getEntry("mimetype");
                if(entry==null||entry.getSize()!=20||!contains(zip,"META-INF/container.xml"))return false;
                byte[] expected="application/epub+zip".getBytes(StandardCharsets.US_ASCII);
                try(InputStream in=zip.getInputStream(entry)){
                    for(byte b:expected)if(in.read()!=(b&255))return false;
                    return in.read()==-1;
                }
            }
            return contains(zip,"[Content_Types].xml") && contains(zip,
                    ext.equals("docx")?"word/document.xml":ext.equals("xlsx")?"xl/workbook.xml":"ppt/presentation.xml");
        }
    }

    private static boolean contains(ZipFile zip,String name){
        ZipEntry entry=zip.getEntry(name);
        return entry!=null&&!entry.isDirectory()&&entry.getSize()>0;
    }
}

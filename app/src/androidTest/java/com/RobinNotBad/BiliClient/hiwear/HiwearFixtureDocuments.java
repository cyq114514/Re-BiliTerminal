package com.RobinNotBad.BiliClient.hiwear;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.InstrumentationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;

/** Installed only in the separate instrumentation APK. No actual system document/user data.
 * Exactly the instrumentation target, signed by the fixture certificate, can open UUID-only
 * temporary files in this provider's cache. No query/listing/paths/production declaration. */
public final class HiwearFixtureDocuments extends ContentProvider {
    public boolean onCreate(){return true;}
    private File selected(Uri u){
        Context c=getContext();int caller=Binder.getCallingUid();
        if(c==null || c.getPackageManager().checkSignatures(caller,android.os.Process.myUid())!=PackageManager.SIGNATURE_MATCH)
            throw new SecurityException();
        boolean allowed=false;
        try{
            PackageManager pm=c.getPackageManager();
            InstrumentationInfo[] registrations=pm.getPackageInfo(c.getPackageName(),PackageManager.GET_INSTRUMENTATION).instrumentation;
            if(registrations!=null)for(InstrumentationInfo test:registrations)
                if(pm.getApplicationInfo(test.targetPackage,0).uid==caller)allowed=true;
        }catch(PackageManager.NameNotFoundException unavailable){throw new SecurityException();}
        String path=u==null?null:u.getEncodedPath();
        if(!allowed || u==null || !("content".equals(u.getScheme()) &&
                (c.getPackageName()+".hiwearfixture").equals(u.getEncodedAuthority())) ||
                path==null || !path.matches("/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}") ||
                u.getEncodedQuery()!=null || u.getEncodedFragment()!=null)throw new SecurityException();
        return new File(c.getCacheDir(),"hiwear-synthetic-"+path.substring(1));
    }
    @Override public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException{
        File f=selected(u);
        if("r".equals(mode))return ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY);
        if(!"w".equals(mode))throw new FileNotFoundException();
        return ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_CREATE|ParcelFileDescriptor.MODE_TRUNCATE|ParcelFileDescriptor.MODE_WRITE_ONLY);
    }
    @Override public int delete(Uri u,String selection,String[] args){return selected(u).delete()?1:0;}
    @Override public String getType(Uri u){selected(u);return "application/octet-stream";}
    @Override public Cursor query(Uri u,String[] p,String s,String[] a,String o){throw new UnsupportedOperationException();}
    @Override public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    @Override public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
}

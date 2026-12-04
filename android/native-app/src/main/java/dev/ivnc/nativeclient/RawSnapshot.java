package dev.ivnc.nativeclient;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.OutputStream;
import java.nio.ByteBuffer;

final class RawSnapshot {
    static Uri save(Context context,byte[] rgba,int w,int h)throws Exception{
        if(w<1||h<1||(long)w*h>8388608||rgba==null||rgba.length!=(long)w*h*4)throw new IllegalArgumentException("Incomplete frame");
        Bitmap bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        Uri uri=null;
        try{
            // Android's native ARGB_8888 bitmap storage uses RGBA byte order.
            bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(rgba));
            bitmap.setHasAlpha(false);
            ContentValues values=new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME,"MacLink-"+w+"x"+h+"-"+System.currentTimeMillis()+".png");
            values.put(MediaStore.Images.Media.MIME_TYPE,"image/png");
            values.put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/MacLink");
            values.put(MediaStore.Images.Media.IS_PENDING,1);
            uri=context.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
            if(uri==null)throw new java.io.IOException("Cannot create PNG");
            try(OutputStream stream=context.getContentResolver().openOutputStream(uri)){
                if(stream==null||!bitmap.compress(Bitmap.CompressFormat.PNG,100,stream))throw new java.io.IOException("PNG encoding failed");
            }
            values.clear();values.put(MediaStore.Images.Media.IS_PENDING,0);
            if(context.getContentResolver().update(uri,values,null,null)!=1)throw new java.io.IOException("Cannot publish PNG");
            return uri;
        }catch(Exception|OutOfMemoryError failure){if(uri!=null)context.getContentResolver().delete(uri,null,null);throw failure;}
        finally{bitmap.recycle();}
    }
}

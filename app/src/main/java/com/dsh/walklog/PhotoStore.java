package com.dsh.walklog;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Build;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** 照片本地存储：压到最长边 1600 的 JPEG 放 App 私有目录，不联网、不上传。 */
public class PhotoStore {
    static final int MAX_EDGE = 1600;
    static final int QUALITY = 82;

    public static File dir(Context c) {
        File d = new File(c.getFilesDir(), "photos");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static File file(Context c, String name) {
        String safe = safeName(name);
        return new File(dir(c), safe);
    }

    public static String safeName(String name) {
        if (name == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9') || ch == '_' || ch == '-') sb.append(ch);
        }
        return sb.toString();
    }

    /** 从 uri 读图 → 缩放 → 存成 <id>.jpg，返回文件名；失败返回 null */
    public static String importUri(Context c, Uri uri, long id) {
        Bitmap bmp = decode(c, uri);
        if (bmp == null) return null;
        try {
            int w = bmp.getWidth(), h = bmp.getHeight();
            int max = Math.max(w, h);
            if (max > MAX_EDGE) {
                float s = MAX_EDGE / (float) max;
                bmp = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)), true);
            }
            String name = "p" + id + ".jpg";
            File f = file(c, name);
            FileOutputStream fo = new FileOutputStream(f);
            bmp.compress(Bitmap.CompressFormat.JPEG, QUALITY, fo);
            fo.flush(); fo.close();
            return name;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap decode(Context c, Uri uri) {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                // ImageDecoder 会自动按 EXIF 方向旋转
                try {
                    ImageDecoder.Source src = ImageDecoder.createSource(c.getContentResolver(), uri);
                    return ImageDecoder.decodeBitmap(src, new ImageDecoder.OnHeaderDecodedListener() {
                        public void onHeaderDecoded(ImageDecoder dec, ImageDecoder.ImageInfo info, ImageDecoder.Source s2) {
                            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                            int max = Math.max(w, h);
                            if (max > MAX_EDGE * 2) {
                                float k = (MAX_EDGE * 2) / (float) max;
                                dec.setTargetSize(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)));
                            }
                            dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        }
                    });
                } catch (Throwable ignored) {}
            }
            // 退化：普通解码 + EXIF 旋转
            byte[] bytes;
            InputStream in = c.getContentResolver().openInputStream(uri);
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            bytes = bos.toByteArray();
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            int sample = 1;
            while (Math.max(opts.outWidth, opts.outHeight) / sample > MAX_EDGE * 2) sample *= 2;
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            if (bmp == null) return null;
            int deg = ExifUtil.orientationDegrees(bytes);
            if (deg != 0) {
                Matrix m = new Matrix();
                m.postRotate(deg);
                Bitmap r = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
                if (r != bmp) bmp.recycle();
                bmp = r;
            }
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean exists(Context c, String name) {
        return file(c, name).isFile();
    }

    public static void delete(Context c, String name) {
        try { File f = file(c, name); if (f.isFile()) f.delete(); } catch (Throwable ignored) {}
    }
}

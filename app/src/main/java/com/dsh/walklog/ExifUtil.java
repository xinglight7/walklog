package com.dsh.walklog;

/**
 * 极简 EXIF 方向读取：只读 Orientation（0x0112）标签，返回需要顺时针旋转的度数。
 * 不认识的文件一律返回 0。
 */
public class ExifUtil {
    public static int orientationDegrees(byte[] jpeg) {
        try {
            if (jpeg == null || jpeg.length < 12) return 0;
            if ((jpeg[0] & 0xFF) != 0xFF || (jpeg[1] & 0xFF) != 0xD8) return 0;
            int i = 2;
            while (i + 4 <= jpeg.length) {
                if ((jpeg[i] & 0xFF) != 0xFF) break;
                int marker = jpeg[i + 1] & 0xFF;
                if (marker == 0xE1) { // APP1
                    int len = ((jpeg[i + 2] & 0xFF) << 8) | (jpeg[i + 3] & 0xFF);
                    int start = i + 4;
                    if (len > 8 && start + 6 <= jpeg.length
                            && jpeg[start] == 'E' && jpeg[start + 1] == 'x' && jpeg[start + 2] == 'i' && jpeg[start + 3] == 'f'
                            && jpeg[start + 4] == 0 && jpeg[start + 5] == 0) {
                        return readTiff(jpeg, start + 6, Math.min(jpeg.length, i + 2 + len));
                    }
                } else if (marker == 0xDA || marker == 0xD9) {
                    break;
                }
                if (marker == 0xFF) { i++; continue; } // 填充字节
                int len = ((jpeg[i + 2] & 0xFF) << 8) | (jpeg[i + 3] & 0xFF);
                if (len < 2) break;
                i += 2 + len;
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private static int readTiff(byte[] b, int tiff, int end) {
        boolean le = b[tiff] == 'I' && b[tiff + 1] == 'I';
        if (!le && !(b[tiff] == 'M' && b[tiff + 1] == 'M')) return 0;
        int ifdOff = tiff + readInt(b, tiff + 4, le);
        if (ifdOff + 2 > end) return 0;
        int count = readShort(b, ifdOff, le);
        int p = ifdOff + 2;
        for (int k = 0; k < count && p + 12 <= end; k++, p += 12) {
            int tag = readShort(b, p, le);
            if (tag == 0x0112) {
                int v = readShort(b, p + 8, le);
                switch (v) {
                    case 3: return 180;
                    case 6: return 90;
                    case 8: return 270;
                    default: return 0;
                }
            }
        }
        return 0;
    }

    private static int readShort(byte[] b, int off, boolean le) {
        int a = b[off] & 0xFF, c = b[off + 1] & 0xFF;
        return le ? (a | (c << 8)) : ((a << 8) | c);
    }

    private static int readInt(byte[] b, int off, boolean le) {
        int a = b[off] & 0xFF, c = b[off + 1] & 0xFF, d = b[off + 2] & 0xFF, e = b[off + 3] & 0xFF;
        return le ? (a | (c << 8) | (d << 16) | (e << 24)) : ((a << 24) | (c << 16) | (d << 8) | e);
    }
}

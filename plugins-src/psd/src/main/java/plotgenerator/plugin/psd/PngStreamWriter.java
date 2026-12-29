package plotgenerator.plugin.psd;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * 极简流式 PNG 写入器（8-bit RGB，filter=None）。
 *
 * <p>逐行接收 RGB 扫描线并立即压缩写出，不把整张图片保存在内存中：
 * 把 16384×16384 的卫星底图提取为背景 PNG 时，常驻内存只有扫描线与
 * 压缩缓冲区（几十 KB），因此不会推高 PSD 导入的峰值内存。</p>
 */
final class PngStreamWriter implements Closeable {

    private static final byte[] SIGNATURE = {
        (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A
    };
    private static final int IDAT_CHUNK_SIZE = 256 * 1024;

    private final OutputStream out;
    private final int width;
    private final int height;
    private final Deflater deflater = new Deflater(Integer.getInteger("plotgenerator.psd.pngLevel", 1));
    private final CRC32 crc = new CRC32();
    private final byte[] idat = new byte[IDAT_CHUNK_SIZE];
    private int idatLength;
    private final byte[] scanline;
    private boolean finished;
    private boolean closed;

    PngStreamWriter(File file, int width, int height) throws IOException {
        if (width <= 0 || height <= 0) {
            throw new IOException("PNG 尺寸无效: " + width + " x " + height);
        }
        this.out = new BufferedOutputStream(new FileOutputStream(file), 1 << 16);
        this.width = width;
        this.height = height;
        this.scanline = new byte[1 + width * 3];
        writeSignatureAndHeader();
    }

    /** 写入一行 RGB 像素（长度必须为 width * 3，顺序 R,G,B）。 */
    void writeRow(byte[] rgb) throws IOException {
        if (finished) {
            throw new IOException("PNG 写入已结束");
        }
        if (rgb.length != width * 3) {
            throw new IllegalArgumentException(
                "扫描线长度应为 " + (width * 3) + "，实际 " + rgb.length);
        }
        System.arraycopy(rgb, 0, scanline, 1, rgb.length);
        // scanline[0] 恒为 0（filter type None）。
        deflater.setInput(scanline, 0, scanline.length);
        while (!deflater.needsInput()) {
            int n = deflater.deflate(idat, idatLength, idat.length - idatLength);
            if (n <= 0) {
                break;
            }
            idatLength += n;
            if (idatLength == idat.length) {
                flushIdat();
            }
        }
    }

    void finish() throws IOException {
        if (finished) {
            return;
        }
        finished = true;
        deflater.finish();
        while (!deflater.finished()) {
            int n = deflater.deflate(idat, idatLength, idat.length - idatLength);
            if (n <= 0) {
                break;
            }
            idatLength += n;
            if (idatLength == idat.length) {
                flushIdat();
            }
        }
        flushIdat();
        writeChunk("IEND", new byte[0], 0, 0);
        out.flush();
        deflater.end();
    }

    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        try {
            finish();
        } finally {
            out.close();
        }
    }

    private void flushIdat() throws IOException {
        if (idatLength <= 0) {
            return;
        }
        writeChunk("IDAT", idat, 0, idatLength);
        idatLength = 0;
    }

    private void writeSignatureAndHeader() throws IOException {
        out.write(SIGNATURE);
        byte[] ihdr = new byte[13];
        putInt(ihdr, 0, width);
        putInt(ihdr, 4, height);
        ihdr[8] = 8;   // bit depth
        ihdr[9] = 2;   // color type: truecolor RGB
        ihdr[10] = 0;  // compression: deflate
        ihdr[11] = 0;  // filter: adaptive
        ihdr[12] = 0;  // interlace: none
        writeChunk("IHDR", ihdr, 0, ihdr.length);
    }

    private void writeChunk(String type, byte[] data, int offset, int length)
            throws IOException {
        writeInt(length);
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        out.write(typeBytes);
        if (length > 0) {
            out.write(data, offset, length);
        }
        crc.reset();
        crc.update(typeBytes);
        if (length > 0) {
            crc.update(data, offset, length);
        }
        writeInt((int) crc.getValue());
    }

    private void writeInt(int value) throws IOException {
        out.write((value >>> 24) & 0xFF);
        out.write((value >>> 16) & 0xFF);
        out.write((value >>> 8) & 0xFF);
        out.write(value & 0xFF);
    }

    private static void putInt(byte[] buffer, int offset, int value) {
        buffer[offset] = (byte) (value >>> 24);
        buffer[offset + 1] = (byte) (value >>> 16);
        buffer[offset + 2] = (byte) (value >>> 8);
        buffer[offset + 3] = (byte) value;
    }
}

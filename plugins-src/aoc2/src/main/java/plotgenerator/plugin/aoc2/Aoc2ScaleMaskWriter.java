package plotgenerator.plugin.aoc2;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * 游戏内 {@code data/scales/provinces/&lt;level&gt;/&lt;id&gt;} 遮罩文件的写出器。
 *
 * <p><b>已核对的二进制格式</b>（与 {@code example/aoc2/Europe} 逐字节一致）：</p>
 * <ol>
 *   <li>未压缩载荷 = 大端 int 宽、大端 int 高、大端 int 2（AOH2DE_SHORT 标记），
 *       随后每个像素一个大端 short：<b>0xFFFE = 省份内部，0x0000 = 外部</b>；</li>
 *   <li>整段载荷以 zlib 压缩（2 字节头 + deflate + 4 字节 Adler32）。</li>
 * </ol>
 *
 * <p><b>几何</b>：遮罩尺寸 = 省份外包矩形 &times; level；顶点坐标 &times; level 后
 * 以外环填充（{@link BufferedImage#TYPE_BYTE_BINARY}，关闭抗锯齿）。
 * 外包矩形取 {@code (maxX-minX)}（不含 +1），与游戏一致。</p>
 */
final class Aoc2ScaleMaskWriter {

    /** 游戏遮罩里的「省份内部」值。 */
    private static final int INSIDE = 0xFFFE;
    private static final int OUTSIDE = 0x0000;

    /** AOH2DE_SHORT 标记。 */
    private static final int FORMAT_MARKER = 2;

    private Aoc2ScaleMaskWriter() {
    }

    /**
     * 写出某个等级的省份遮罩。
     *
     * @param xs    省份外环顶点 X（整数像素）
     * @param ys    省份外环顶点 Y
     * @param level 比例等级（1、3、4、5、6）
     * @param file  目标文件
     */
    static void writeMask(int[] xs, int[] ys, int level, File file) throws IOException {
        if (xs == null || xs.length == 0) {
            // 退化省份：写一个全「外部」的最小遮罩，保证文件存在且可解析
            byte[] empty = new byte[12 + 2];
            writeBigEndianInt(empty, 0, 1);
            writeBigEndianInt(empty, 4, 1);
            writeBigEndianInt(empty, 8, FORMAT_MARKER);
            writeRawMask(empty, file);
            return;
        }
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (int i = 0; i < xs.length; i++) {
            minX = Math.min(minX, xs[i]);
            minY = Math.min(minY, ys[i]);
            maxX = Math.max(maxX, xs[i]);
            maxY = Math.max(maxY, ys[i]);
        }
        int width = Math.max(1, (maxX - minX) * level);
        int height = Math.max(1, (maxY - minY) * level);

        // 遮罩载荷 = 12 + width*height*2 字节；省份过大时会溢出 int，
        // 静默回绕成负数后会写出一个坏文件让游戏闪退，必须明确拦截
        long payloadSize = 12L + (long) width * (long) height * 2L;
        if (payloadSize > Integer.MAX_VALUE) {
            throw new IOException("省份遮罩过大：等级 " + level + " 下需要 "
                    + payloadSize + " 字节（上限 " + Integer.MAX_VALUE + "）。"
                    + "请降低比例等级或缩小该省份。");
        }

        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_BINARY);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_OFF);
            graphics.setColor(Color.WHITE);
            Path2D.Double path = new Path2D.Double(Path2D.WIND_EVEN_ODD);
            for (int i = 0; i < xs.length; i++) {
                double x = (xs[i] - minX) * (double) level;
                double y = (ys[i] - minY) * (double) level;
                if (i == 0) {
                    path.moveTo(x, y);
                } else {
                    path.lineTo(x, y);
                }
            }
            path.closePath();
            graphics.fill(path);
        } finally {
            graphics.dispose();
        }

        byte[] payload = new byte[12 + width * height * 2];
        writeBigEndianInt(payload, 0, width);
        writeBigEndianInt(payload, 4, height);
        writeBigEndianInt(payload, 8, FORMAT_MARKER);
        int offset = 12;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int value = (image.getRGB(x, y) & 0x00FFFFFF) != 0 ? INSIDE : OUTSIDE;
                payload[offset++] = (byte) (value >>> 8);
                payload[offset++] = (byte) value;
            }
        }
        writeRawMask(payload, file);
    }

    /** 压缩并写出已编码的载荷。 */
    private static void writeRawMask(byte[] payload, File file) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建遮罩目录: " + parent.getAbsolutePath());
        }
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION);
        try (DeflaterOutputStream out = new DeflaterOutputStream(compressed, deflater)) {
            out.write(payload);
        } finally {
            deflater.end();
        }
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(compressed.toByteArray());
        }
    }

    private static void writeBigEndianInt(byte[] buffer, int offset, int value) {
        buffer[offset] = (byte) (value >>> 24);
        buffer[offset + 1] = (byte) (value >>> 16);
        buffer[offset + 2] = (byte) (value >>> 8);
        buffer[offset + 3] = (byte) value;
    }
}

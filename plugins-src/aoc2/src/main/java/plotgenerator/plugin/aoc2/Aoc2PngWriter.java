package plotgenerator.plugin.aoc2;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * 流式写出「全透明」PNG，用于 AoH2DE 地图的 {@code overlays/} 地形遮罩。
 *
 * <p>AoH2DE 地图目录自带 {@code overlays/high/<terrain>_mask.png}（与地图
 * 等大）与 {@code overlays/low/<terrain>_mask.png}（宽高各一半）共 10 张
 * 地形叠加遮罩。它们只是半透明地形贴图：没有对应地形的地方 alpha 为 0。
 * 自定义地图若完全不写这些文件，游戏在渲染地形层时按固定路径加载贴图可能
 * 直接失败；这里逐行写出全透明 RGBA PNG，尺寸与游戏约定一致，内容为空
 * 即「没有额外地形叠加」，不会影响玩法。</p>
 *
 * <p>实现上不创建 {@code BufferedImage}：按行把「filter=0 + 全 0 像素」喂给
 * {@link DeflaterOutputStream}，再手工拼 IHDR/IDAT/IEND 三个 PNG chunk，
 * 即使地图是 16384×16384 也只需要几十 KB 的堆内存。</p>
 */
final class Aoc2PngWriter {

    private static final byte[] PNG_SIGNATURE = {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };

    private Aoc2PngWriter() {
    }

    /**
     * 写出一张 {@code width × height} 的全透明 RGBA PNG。
     *
     * @param file   目标文件（父目录不存在时自动创建）
     * @param width  图像宽度（像素，必须 &gt; 0）
     * @param height 图像高度（像素，必须 &gt; 0）
     */
    static void writeTransparent(File file, int width, int height) throws IOException {
        writeTransparent(new File[] {file}, width, height);
    }

    /**
     * 批量写出多张同尺寸的全透明 PNG：只压缩一次 IDAT，再复用到每个文件。
     * （5 张地形遮罩尺寸相同，大图上可省掉 4/5 的压缩耗时。）
     */
    static void writeTransparent(File[] files, int width, int height) throws IOException {
        if (width <= 0 || height <= 0) {
            throw new IOException("非法遮罩尺寸: " + width + "x" + height);
        }
        // 先压缩 IDAT 数据：每行 = 1 字节 filter(0) + width*4 字节 RGBA(0,0,0,0)
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION);
        try (DeflaterOutputStream zout = new DeflaterOutputStream(compressed, deflater)) {
            byte[] row = new byte[1 + width * 4];
            for (int y = 0; y < height; y++) {
                zout.write(row);
            }
        } finally {
            deflater.end();
        }
        byte[] idat = compressed.toByteArray();

        // IHDR：宽、高、8 位、RGBA(6)、压缩 0、滤波 0、隔行 0
        ByteArrayOutputStream ihdr = new ByteArrayOutputStream(13);
        writeInt(ihdr, width);
        writeInt(ihdr, height);
        ihdr.write(8);
        ihdr.write(6);
        ihdr.write(0);
        ihdr.write(0);
        ihdr.write(0);
        byte[] ihdrBytes = ihdr.toByteArray();

        for (File file : files) {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IOException("无法创建目录: " + parent.getAbsolutePath());
            }
            try (BufferedOutputStream out = new BufferedOutputStream(
                    new FileOutputStream(file))) {
                out.write(PNG_SIGNATURE);
                writeChunk(out, "IHDR", ihdrBytes);
                writeChunk(out, "IDAT", idat);
                writeChunk(out, "IEND", new byte[0]);
            }
        }
    }

    private static void writeChunk(BufferedOutputStream out, String type, byte[] data)
            throws IOException {
        byte[] typeBytes = type.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        writeInt(out, data.length);
        out.write(typeBytes);
        out.write(data);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        writeInt(out, (int) crc.getValue());
    }

    private static void writeInt(ByteArrayOutputStream out, int value) {
        out.write((value >>> 24) & 0xFF);
        out.write((value >>> 16) & 0xFF);
        out.write((value >>> 8) & 0xFF);
        out.write(value & 0xFF);
    }

    private static void writeInt(BufferedOutputStream out, int value) throws IOException {
        out.write((value >>> 24) & 0xFF);
        out.write((value >>> 16) & 0xFF);
        out.write((value >>> 8) & 0xFF);
        out.write(value & 0xFF);
    }
}

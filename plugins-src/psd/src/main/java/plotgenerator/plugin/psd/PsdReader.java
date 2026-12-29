package plotgenerator.plugin.psd;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/**
 * 低内存 PSD 解析器：只读取头部、图像资源（工作路径）与图层目录元数据，
 * 像素通道按需定位并逐行流式解码（Raw / PackBits RLE，8-bit），
 * 不会把整张合成图或无关图层解码成 ARGB 图像。
 */
final class PsdReader implements Closeable {

    private static final int MAX_PATH_RESOURCE_BYTES = 64 * 1024 * 1024;
    private static final int MAX_VECTOR_MASK_BYTES = 64 * 1024 * 1024;

    private final File file;
    private final PsdInput input;
    private final Header header;
    private final List<Layer> layers = new ArrayList<>();
    private final List<byte[]> pathResources = new ArrayList<>();

    private PsdReader(File file, PsdInput input, Header header) {
        this.file = file;
        this.input = input;
        this.header = header;
    }

    static PsdReader open(File file) throws IOException {
        if (file == null) {
            throw new IOException("PSD 文件为空");
        }
        if (!file.isFile()) {
            throw new IOException("PSD 文件不存在: " + file.getAbsolutePath());
        }
        PsdInput in = new PsdInput(file);
        try {
            Header header = readHeader(in);
            PsdReader reader = new PsdReader(file, in, header);
            reader.readColorModeData();
            reader.readImageResources();
            reader.readLayerAndMaskInfo();
            return reader;
        } catch (IOException | RuntimeException ex) {
            in.close();
            if (ex instanceof IOException) {
                throw (IOException) ex;
            }
            throw new IOException("解析 PSD 失败: " + ex.getMessage(), ex);
        }
    }

    File getFile() {
        return file;
    }

    Header getHeader() {
        return header;
    }

    List<Layer> getLayers() {
        return new ArrayList<>(layers);
    }

    List<Subpath> readResourceVectorPaths() {
        List<Subpath> result = new ArrayList<>();
        for (byte[] data : pathResources) {
            parsePathRecords(data, 0, result);
        }
        return result;
    }

    List<Subpath> readLayerVectorPaths(String layerName) {
        List<Subpath> result = new ArrayList<>();
        Layer target = null;
        for (Layer layer : layers) {
            if (layer.name.equals(layerName)) {
                target = layer;
                break;
            }
        }
        if (target == null) {
            for (Layer layer : layers) {
                if (layer.name.equalsIgnoreCase(layerName)) {
                    target = layer;
                    break;
                }
            }
        }
        if (target != null && target.vectorMaskData != null) {
            parsePathRecords(target.vectorMaskData, 0, result);
        }
        return result;
    }

    // ------------------------------------------------------------------
    // Header / sections
    // ------------------------------------------------------------------

    private static Header readHeader(PsdInput in) throws IOException {
        String signature = in.readAscii(4);
        if (!"8BPS".equals(signature)) {
            throw new IOException("不是有效的 PSD 文件（文件头签名为 \""
                + signature + "\"）");
        }
        Header h = new Header();
        h.version = in.readUnsignedShort();
        if (h.version != 1 && h.version != 2) {
            throw new IOException("不支持的 PSD 版本: " + h.version);
        }
        in.skip(6);
        h.channels = in.readUnsignedShort();
        h.height = in.readInt();
        h.width = in.readInt();
        h.depth = in.readUnsignedShort();
        h.colorMode = in.readUnsignedShort();
        if (h.width <= 0 || h.height <= 0) {
            throw new IOException("PSD 画布尺寸无效: " + h.width + "x" + h.height);
        }
        if (h.depth != 8) {
            throw new IOException("仅支持 8-bit PSD（当前位深: " + h.depth + "）");
        }
        return h;
    }

    private void readColorModeData() throws IOException {
        long length = input.readUnsignedInt();
        input.skip(length);
    }

    private void readImageResources() throws IOException {
        long length = input.readUnsignedInt();
        long end = input.position() + length;
        while (input.position() + 12 <= end) {
            long blockStart = input.position();
            String signature = input.readAscii(4);
            if (!"8BIM".equals(signature)) {
                input.seek(blockStart + 1);
                continue;
            }
            int id = input.readUnsignedShort();
            int nameLength = input.readUnsignedByte();
            input.skip(nameLength);
            if (((1 + nameLength) & 1) != 0) {
                input.skip(1);
            }
            long size = input.readUnsignedInt();
            long dataStart = input.position();
            if (id >= 2000 && id <= 2997 && size > 0 && size <= MAX_PATH_RESOURCE_BYTES) {
                byte[] data = new byte[(int) size];
                input.readFully(data, 0, data.length);
                pathResources.add(data);
            }
            long next = dataStart + size;
            if ((size & 1L) != 0) {
                next++;
            }
            input.seek(Math.min(next, end));
        }
        input.seek(end);
    }

    private void readLayerAndMaskInfo() throws IOException {
        long sectionLength = readSectionLength(header.version);
        long sectionEnd = input.position() + sectionLength;
        if (sectionLength <= 0) {
            input.seek(sectionEnd);
            return;
        }
        long infoLength = readSectionLength(header.version);
        long infoEnd = input.position() + infoLength;
        if (infoLength > 0) {
            int rawCount = input.readShort();
            int layerCount = Math.abs(rawCount);
            for (int i = 0; i < layerCount; i++) {
                Layer layer = readLayerRecord(i);
                layers.add(layer);
            }
            long channelCursor = input.position();
            for (Layer layer : layers) {
                for (ChannelInfo channel : layer.channels) {
                    channel.offset = channelCursor;
                    channelCursor += Math.max(0L, channel.length);
                }
            }
            input.seek(infoEnd);
        } else {
            input.seek(infoEnd);
        }
        input.seek(sectionEnd);
    }

    private Layer readLayerRecord(int index) throws IOException {
        Layer layer = new Layer();
        layer.index = index;
        layer.top = input.readInt();
        layer.left = input.readInt();
        layer.bottom = input.readInt();
        layer.right = input.readInt();
        int channelCount = input.readUnsignedShort();
        for (int i = 0; i < channelCount; i++) {
            ChannelInfo info = new ChannelInfo();
            info.id = input.readShort();
            info.length = header.version == 2
                ? input.readLong()
                : input.readUnsignedInt();
            layer.channels.add(info);
        }
        input.readAscii(4); // blend mode signature
        input.readAscii(4); // blend mode key
        layer.opacity = input.readUnsignedByte();
        input.readUnsignedByte(); // clipping
        layer.flags = input.readUnsignedByte();
        input.readUnsignedByte(); // filler
        // Photoshop 的 flags bit1 实际是「隐藏」标志：0 表示可见。
        layer.visible = (layer.flags & 0x02) == 0;

        long extraLength = input.readUnsignedInt();
        long extraEnd = input.position() + extraLength;
        long maskLength = input.readUnsignedInt();
        input.skip(maskLength);
        long blendingLength = input.readUnsignedInt();
        input.skip(blendingLength);

        int nameLength = input.readUnsignedByte();
        String name = input.readAscii(nameLength);
        int namePad = (4 - ((1 + nameLength) % 4)) % 4;
        input.skip(namePad);

        String unicodeName = null;
        while (input.position() + 12 <= extraEnd) {
            long blockStart = input.position();
            String signature = input.readAscii(4);
            if (!"8BIM".equals(signature) && !"8B64".equals(signature)) {
                input.seek(blockStart + 1);
                continue;
            }
            String key = input.readAscii(4);
            long length = "8B64".equals(signature)
                ? input.readLong()
                : input.readUnsignedInt();
            long dataStart = input.position();
            if (length < 0 || dataStart + length > extraEnd + 4) {
                break;
            }
            if ("luni".equals(key) && length >= 4 && length <= 16 * 1024 * 1024) {
                int charCount = input.readInt();
                int bytes = Math.max(0, Math.min(charCount * 2,
                    (int) Math.min(Integer.MAX_VALUE, length - 4)));
                if (bytes > 0) {
                    byte[] buffer = new byte[bytes];
                    input.readFully(buffer, 0, bytes);
                    unicodeName = new String(buffer, StandardCharsets.UTF_16BE)
                        .replace("\u0000", "");
                }
            } else if (("vmsk".equals(key) || "vsms".equals(key))
                    && length > 8 && length <= MAX_VECTOR_MASK_BYTES) {
                // 跳过 version(4) + flags(4)，保留路径记录部分。
                input.skip(8);
                byte[] buffer = new byte[(int) (length - 8)];
                input.readFully(buffer, 0, buffer.length);
                layer.vectorMaskData = buffer;
            }
            long next = dataStart + length;
            if ((length & 1L) != 0) {
                next++;
            }
            if (next > extraEnd) {
                next = extraEnd;
            }
            if (next < extraEnd) {
                long probe = input.position();
                input.seek(next);
                String peek = input.readAscii(4);
                if (!"8BIM".equals(peek) && !"8B64".equals(peek)) {
                    input.seek(next + 1);
                    String peek2 = input.readAscii(4);
                    if ("8BIM".equals(peek2) || "8B64".equals(peek2)) {
                        next++;
                    }
                }
                input.seek(probe);
            }
            input.seek(next);
        }
        input.seek(extraEnd);

        String finalName = unicodeName;
        if (finalName == null || finalName.trim().isEmpty()) {
            finalName = name == null ? "" : name.trim();
        }
        if (finalName.isEmpty()) {
            finalName = "Layer " + (index + 1);
        }
        layer.name = finalName;
        return layer;
    }

    private long readSectionLength(int version) throws IOException {
        return version == 2 ? input.readLong() : input.readUnsignedInt();
    }

    // ------------------------------------------------------------------
    // Channel decoding
    // ------------------------------------------------------------------

    /**
     * 将图层解码为单通道二值掩码（BitSet，1 bit/像素）。
     * 优先使用透明通道 -1；透明通道没有有效变化（整层不透明）时回退到 RGB 亮度。
     * 分割阈值用 Otsu 自适应计算，背景极性按图层边框主色判断，
     * 因此白底浅灰细线、黑底白线、透明底半透明笔触都能正确提取。
     */
    Mask decodeLayerMask(Layer layer) throws IOException {
        int width = layer.width();
        int height = layer.height();
        if (width <= 0 || height <= 0) {
            return new Mask(layer.left, layer.top, 0, 0, new BitSet(0), false);
        }
        long pixelCount = (long) width * (long) height;
        if (pixelCount > Integer.MAX_VALUE - 8L) {
            throw new IOException("图层尺寸过大，无法用位图掩码表示: "
                + width + "x" + height);
        }
        int bitCount = (int) pixelCount;
        BitSet bits = new BitSet(bitCount);

        ChannelInfo alpha = layer.findChannel(-1);
        ChannelInfo red = layer.findChannel(0);
        ChannelInfo green = layer.findChannel(1);
        ChannelInfo blue = layer.findChannel(2);

        // 透明通道优先，但只有它确实区分了前景/背景时才使用。
        // 很多 PSD 图层的 alpha 是全不透明（例如整层白底 + 浅灰线稿），
        // 此时必须退回 RGB 亮度判断，否则整张矩形都会变成前景。
        if (alpha != null && alpha.length > 2) {
            if (decodeAlphaMask(alpha, width, height, bits)) {
                return new Mask(layer.left, layer.top, width, height, bits, false);
            }
            bits.clear();
        }

        boolean useRgb = red != null && green != null && blue != null
            && red.length > 2 && green.length > 2 && blue.length > 2;
        ChannelInfo single = null;
        if (!useRgb) {
            single = red != null && red.length > 2
                ? red
                : firstUsableChannel(layer);
            if (single == null) {
                return new Mask(layer.left, layer.top, width, height, bits, false);
            }
        }
        boolean photographic = decodeColorMask(
            useRgb ? red : single,
            useRgb ? green : null,
            useRgb ? blue : null,
            width, height, bits);
        return new Mask(layer.left, layer.top, width, height, bits, photographic);
    }

    /**
     * 以最长边约 maxDimension 的降采样网格读取图层 RGB 颜色（卫星底图海陆判定用）。
     * 只按采样行随机访问并解码，不把整层照片展开成 ARGB；透明像素记为 -1。
     * 单通道灰度图层按 R=G=B 处理。
     */
    RgbGrid decodeLayerRgbGrid(Layer layer, int maxDimension) throws IOException {
        int width = layer.width();
        int height = layer.height();
        if (width <= 0 || height <= 0) {
            return null;
        }
        int step = Math.max(1, (int) Math.ceil(
            Math.max(width, height) / (double) Math.max(1, maxDimension)));
        int gridWidth = (width + step - 1) / step;
        int gridHeight = (height + step - 1) / step;
        ChannelInfo red = layer.findChannel(0);
        ChannelInfo green = layer.findChannel(1);
        ChannelInfo blue = layer.findChannel(2);
        ChannelInfo alpha = layer.findChannel(-1);
        boolean hasRgb = red != null && green != null && blue != null
            && red.length > 2 && green.length > 2 && blue.length > 2;
        if (!hasRgb) {
            red = firstUsableChannel(layer);
            if (red == null) {
                return null;
            }
        }
        ChannelInfo alphaChannel = alpha != null && alpha.length > 2 ? alpha : null;
        int[] pixels = new int[gridWidth * gridHeight];
        Arrays.fill(pixels, -1);
        byte[] rowR = new byte[width];
        byte[] rowG = hasRgb ? new byte[width] : null;
        byte[] rowB = hasRgb ? new byte[width] : null;
        byte[] rowA = alphaChannel != null ? new byte[width] : null;
        RowDecoder rReader = new RowDecoder(input, red, width, height, header.version);
        RowDecoder gReader = hasRgb
            ? new RowDecoder(input, green, width, height, header.version) : null;
        RowDecoder bReader = hasRgb
            ? new RowDecoder(input, blue, width, height, header.version) : null;
        RowDecoder aReader = alphaChannel != null
            ? new RowDecoder(input, alphaChannel, width, height, header.version) : null;
        try {
            for (int gy = 0; gy < gridHeight; gy++) {
                int y = Math.min(height - 1, gy * step + step / 2);
                rReader.readRow(y, rowR);
                if (gReader != null) {
                    gReader.readRow(y, rowG);
                }
                if (bReader != null) {
                    bReader.readRow(y, rowB);
                }
                if (aReader != null) {
                    aReader.readRow(y, rowA);
                }
                int base = gy * gridWidth;
                for (int gx = 0; gx < gridWidth; gx++) {
                    int x = Math.min(width - 1, gx * step + step / 2);
                    if (rowA != null && (rowA[x] & 0xFF) < 128) {
                        continue;
                    }
                    int r = rowR[x] & 0xFF;
                    int g = hasRgb ? rowG[x] & 0xFF : r;
                    int b = hasRgb ? rowB[x] & 0xFF : r;
                    pixels[base + gx] = (r << 16) | (g << 8) | b;
                }
            }
        } finally {
            rReader.close();
            if (gReader != null) {
                gReader.close();
            }
            if (bReader != null) {
                bReader.close();
            }
            if (aReader != null) {
                aReader.close();
            }
        }
        return new RgbGrid(layer.left, layer.top, width, height, step,
            gridWidth, gridHeight, pixels);
    }

    /**
     * 把指定图层按画布范围流式写成 PNG 背景图（最长边约 maxDimension，
     * 最近邻采样；图层未覆盖的画布区域与透明像素填白）。
     *
     * <p>逐行读取 + 逐行压缩写出，内存占用与画布大小无关；用于把卫星/彩色
     * 底图图层作为导出地图的背景图。单通道灰度图层按 R=G=B 处理。</p>
     */
    void exportLayerPng(Layer layer, File outFile, int maxDimension)
            throws IOException {
        if (layer == null) {
            throw new IOException("未指定底图图层");
        }
        int canvasWidth = header.width;
        int canvasHeight = header.height;
        if (canvasWidth <= 0 || canvasHeight <= 0) {
            throw new IOException("PSD 画布尺寸无效: "
                + canvasWidth + " x " + canvasHeight);
        }
        int maxDim = Math.max(64, maxDimension);
        int step = Math.max(1, (int) Math.ceil(
            Math.max(canvasWidth, canvasHeight) / (double) maxDim));
        int outWidth = (canvasWidth + step - 1) / step;
        int outHeight = (canvasHeight + step - 1) / step;

        int layerWidth = layer.width();
        int layerHeight = layer.height();
        ChannelInfo red = layer.findChannel(0);
        ChannelInfo green = layer.findChannel(1);
        ChannelInfo blue = layer.findChannel(2);
        ChannelInfo alpha = layer.findChannel(-1);
        boolean hasRgb = red != null && green != null && blue != null
            && red.length > 2 && green.length > 2 && blue.length > 2;
        if (!hasRgb) {
            red = firstUsableChannel(layer);
            if (red == null) {
                throw new IOException("底图图层 \"" + layer.name
                    + "\" 没有可读取的颜色通道");
            }
        }
        ChannelInfo alphaChannel =
            alpha != null && alpha.length > 2 ? alpha : null;

        // 预计算每个输出列对应的图层列（-1 表示超出图层，填白）。
        int[] columnInLayer = new int[outWidth];
        for (int gx = 0; gx < outWidth; gx++) {
            int cx = Math.min(canvasWidth - 1, gx * step + step / 2);
            int lx = cx - layer.left;
            columnInLayer[gx] = (lx >= 0 && lx < layerWidth) ? lx : -1;
        }

        byte[] rowR = new byte[Math.max(1, layerWidth)];
        byte[] rowG = hasRgb ? new byte[layerWidth] : null;
        byte[] rowB = hasRgb ? new byte[layerWidth] : null;
        byte[] rowA = alphaChannel != null ? new byte[layerWidth] : null;
        RowDecoder rReader = new RowDecoder(
            input, red, layerWidth, layerHeight, header.version);
        RowDecoder gReader = hasRgb
            ? new RowDecoder(input, green, layerWidth, layerHeight, header.version)
            : null;
        RowDecoder bReader = hasRgb
            ? new RowDecoder(input, blue, layerWidth, layerHeight, header.version)
            : null;
        RowDecoder aReader = alphaChannel != null
            ? new RowDecoder(input, alphaChannel, layerWidth, layerHeight,
                header.version)
            : null;
        File parent = outFile.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("无法创建背景图目录: " + parent.getAbsolutePath());
        }
        byte[] rgbRow = new byte[outWidth * 3];
        try (PngStreamWriter png = new PngStreamWriter(outFile, outWidth, outHeight)) {
            try {
                for (int gy = 0; gy < outHeight; gy++) {
                    int cy = Math.min(canvasHeight - 1, gy * step + step / 2);
                    int ly = cy - layer.top;
                    boolean hasRow = layerWidth > 0 && layerHeight > 0
                        && ly >= 0 && ly < layerHeight;
                    if (hasRow) {
                        rReader.readRow(ly, rowR);
                        if (gReader != null) {
                            gReader.readRow(ly, rowG);
                        }
                        if (bReader != null) {
                            bReader.readRow(ly, rowB);
                        }
                        if (aReader != null) {
                            aReader.readRow(ly, rowA);
                        }
                    }
                    int p = 0;
                    for (int gx = 0; gx < outWidth; gx++) {
                        int lx = hasRow ? columnInLayer[gx] : -1;
                        if (lx < 0) {
                            rgbRow[p++] = (byte) 255;
                            rgbRow[p++] = (byte) 255;
                            rgbRow[p++] = (byte) 255;
                            continue;
                        }
                        int a = rowA != null ? (rowA[lx] & 0xFF) : 255;
                        int r = rowR[lx] & 0xFF;
                        int g = hasRgb ? (rowG[lx] & 0xFF) : r;
                        int b = hasRgb ? (rowB[lx] & 0xFF) : r;
                        if (a == 0) {
                            r = 255;
                            g = 255;
                            b = 255;
                        } else if (a < 255) {
                            // 半透明像素与白色背景混合。
                            int inv = 255 - a;
                            r = (r * a + 255 * inv + 127) / 255;
                            g = (g * a + 255 * inv + 127) / 255;
                            b = (b * a + 255 * inv + 127) / 255;
                        }
                        rgbRow[p++] = (byte) r;
                        rgbRow[p++] = (byte) g;
                        rgbRow[p++] = (byte) b;
                    }
                    png.writeRow(rgbRow);
                }
            } finally {
                rReader.close();
                if (gReader != null) {
                    gReader.close();
                }
                if (bReader != null) {
                    bReader.close();
                }
                if (aReader != null) {
                    aReader.close();
                }
            }
            png.finish();
        }
    }

    /**
     * 解码透明通道为掩码。返回 false 表示 alpha 没有有效变化（全透明/全不透明），
     * 调用方应回退到 RGB 亮度。
     */
    private boolean decodeAlphaMask(ChannelInfo alpha, int width, int height,
                                    BitSet bits) throws IOException {
        int[] hist = new int[256];
        int[] borderHist = new int[256];
        long borderTotal = 0;
        RowDecoder reader = new RowDecoder(
            input, alpha, width, height, header.version);
        try {
            byte[] row = new byte[width];
            for (int y = 0; y < height; y++) {
                if (!reader.readNextRow(row)) {
                    break;
                }
                boolean borderRow = (y == 0 || y == height - 1);
                for (int x = 0; x < width; x++) {
                    int value = row[x] & 0xFF;
                    hist[value]++;
                    if (borderRow || x == 0 || x == width - 1) {
                        borderHist[value]++;
                        borderTotal++;
                    }
                }
            }
        } finally {
            reader.close();
        }
        int min = -1;
        int max = -1;
        for (int i = 0; i < 256; i++) {
            if (hist[i] > 0) {
                if (min < 0) {
                    min = i;
                }
                max = i;
            }
        }
        if (min < 0 || max - min < 4) {
            return false;
        }
        int threshold = otsuThreshold(hist);
        int background = dominantValue(borderHist, borderTotal);
        if (background < 0) {
            background = dominantValue(hist, (long) width * (long) height);
        }
        boolean foregroundBrighter = background <= threshold;

        RowDecoder second = new RowDecoder(
            input, alpha, width, height, header.version);
        long foreground = 0;
        try {
            byte[] row = new byte[width];
            for (int y = 0; y < height; y++) {
                if (!second.readNextRow(row)) {
                    break;
                }
                int rowBase = y * width;
                for (int x = 0; x < width; x++) {
                    int value = row[x] & 0xFF;
                    boolean fg = foregroundBrighter
                        ? value > threshold : value <= threshold;
                    if (fg) {
                        bits.set(rowBase + x);
                        foreground++;
                    }
                }
            }
        } finally {
            second.close();
        }
        return foreground > 0;
    }

    /**
     * 按 RGB 亮度或单通道灰度自适应二值化，并按边框主色判断前景极性。
     * 返回 true 表示该图层明显是彩色照片/卫星图（大量像素有彩度），
     * 不适合当作海陆二值底图。
     */
    private boolean decodeColorMask(
            ChannelInfo main, ChannelInfo green, ChannelInfo blue,
            int width, int height, BitSet bits) throws IOException {
        int[] hist = new int[256];
        int[] borderHist = new int[256];
        long borderTotal = 0;
        long total = 0;
        long chromatic = 0;
        RowDecoder mainReader = new RowDecoder(
            input, main, width, height, header.version);
        RowDecoder greenReader = green != null
            ? new RowDecoder(input, green, width, height, header.version) : null;
        RowDecoder blueReader = blue != null
            ? new RowDecoder(input, blue, width, height, header.version) : null;
        try {
            byte[] row = new byte[width];
            byte[] rowG = greenReader != null ? new byte[width] : null;
            byte[] rowB = blueReader != null ? new byte[width] : null;
            for (int y = 0; y < height; y++) {
                if (!mainReader.readNextRow(row)) {
                    break;
                }
                if (greenReader != null) {
                    greenReader.readNextRow(rowG);
                }
                if (blueReader != null) {
                    blueReader.readNextRow(rowB);
                }
                boolean borderRow = (y == 0 || y == height - 1);
                for (int x = 0; x < width; x++) {
                    int luminance = luminanceAt(row, rowG, rowB, x,
                        greenReader != null);
                    hist[luminance]++;
                    total++;
                    if (greenReader != null) {
                        int r = row[x] & 0xFF;
                        int g = rowG[x] & 0xFF;
                        int b = rowB[x] & 0xFF;
                        int max = Math.max(r, Math.max(g, b));
                        int min = Math.min(r, Math.min(g, b));
                        if (max - min > 24) {
                            chromatic++;
                        }
                    }
                    if (borderRow || x == 0 || x == width - 1) {
                        borderHist[luminance]++;
                        borderTotal++;
                    }
                }
            }
        } finally {
            mainReader.close();
            if (greenReader != null) {
                greenReader.close();
            }
            if (blueReader != null) {
                blueReader.close();
            }
        }
        int min = -1;
        int max = -1;
        for (int i = 0; i < 256; i++) {
            if (hist[i] > 0) {
                if (min < 0) {
                    min = i;
                }
                max = i;
            }
        }
        if (min < 0 || max - min < 4) {
            return false;
        }
        boolean photographic = greenReader != null && total > 0
            && chromatic * 5 > total;
        int threshold = otsuThreshold(hist);
        int background = dominantValue(borderHist, borderTotal);
        if (background < 0) {
            background = dominantValue(hist, total);
        }
        boolean foregroundBrighter = background <= threshold;

        RowDecoder main2 = new RowDecoder(
            input, main, width, height, header.version);
        RowDecoder green2 = green != null
            ? new RowDecoder(input, green, width, height, header.version) : null;
        RowDecoder blue2 = blue != null
            ? new RowDecoder(input, blue, width, height, header.version) : null;
        try {
            byte[] row = new byte[width];
            byte[] rowG = green2 != null ? new byte[width] : null;
            byte[] rowB = blue2 != null ? new byte[width] : null;
            for (int y = 0; y < height; y++) {
                if (!main2.readNextRow(row)) {
                    break;
                }
                if (green2 != null) {
                    green2.readNextRow(rowG);
                }
                if (blue2 != null) {
                    blue2.readNextRow(rowB);
                }
                int rowBase = y * width;
                for (int x = 0; x < width; x++) {
                    int luminance = luminanceAt(row, rowG, rowB, x,
                        green2 != null);
                    boolean fg = foregroundBrighter
                        ? luminance > threshold : luminance <= threshold;
                    if (fg) {
                        bits.set(rowBase + x);
                    }
                }
            }
        } finally {
            main2.close();
            if (green2 != null) {
                green2.close();
            }
            if (blue2 != null) {
                blue2.close();
            }
        }
        return photographic;
    }

    private static int luminanceAt(byte[] row, byte[] rowG, byte[] rowB,
                                   int x, boolean hasColor) {
        if (!hasColor) {
            return row[x] & 0xFF;
        }
        int r = row[x] & 0xFF;
        int g = rowG[x] & 0xFF;
        int b = rowB[x] & 0xFF;
        return (r * 299 + g * 587 + b * 114) / 1000;
    }

    /** 返回直方图中占比过半的最亮/最暗主色；没有明显主色时返回 -1。 */
    private static int dominantValue(int[] hist, long total) {
        if (total <= 0) {
            return -1;
        }
        int best = 0;
        int bestCount = hist[0];
        for (int i = 1; i < 256; i++) {
            if (hist[i] > bestCount) {
                bestCount = hist[i];
                best = i;
            }
        }
        return (long) bestCount * 5 >= total * 3 ? best : -1;
    }

    /** Otsu 最大类间方差阈值：返回使 [0..t] 与 [t+1..255] 分离的最佳 t。 */
    private static int otsuThreshold(int[] hist) {
        long total = 0;
        double sumAll = 0.0;
        for (int i = 0; i < 256; i++) {
            total += hist[i];
            sumAll += (double) i * hist[i];
        }
        if (total <= 0) {
            return 127;
        }
        long weightBackground = 0;
        double sumBackground = 0.0;
        double bestVariance = -1.0;
        int bestThreshold = 127;
        for (int t = 0; t < 256; t++) {
            weightBackground += hist[t];
            if (weightBackground == 0) {
                continue;
            }
            long weightForeground = total - weightBackground;
            if (weightForeground == 0) {
                break;
            }
            sumBackground += (double) t * hist[t];
            double meanBackground = sumBackground / weightBackground;
            double meanForeground =
                (sumAll - sumBackground) / weightForeground;
            double diff = meanBackground - meanForeground;
            double variance = (double) weightBackground * weightForeground
                * diff * diff;
            if (variance > bestVariance) {
                bestVariance = variance;
                bestThreshold = t;
            }
        }
        return bestThreshold;
    }

    private static ChannelInfo firstUsableChannel(Layer layer) {
        for (ChannelInfo channel : layer.channels) {
            if (channel.length > 2) {
                return channel;
            }
        }
        return null;
    }

    private static final class RowDecoder implements Closeable {
        private final PsdInput input;
        private final int width;
        private final int height;
        private final int compression;
        private final long channelEnd;
        private final int[] rowCounts;
        private final long[] rowOffsets;
        private final long rowDataPosition;
        private int nextRow;
        private byte[] compressed = new byte[1024];

        RowDecoder(PsdInput input, ChannelInfo channel, int width, int height,
                   int version) throws IOException {
            this.input = input;
            this.width = width;
            this.height = height;
            long start = channel.offset;
            long length = channel.length;
            this.channelEnd = start + Math.max(0L, length);
            if (length < 2) {
                throw new IOException("PSD 图层通道数据过短");
            }
            input.seek(start);
            this.compression = input.readUnsignedShort();
            if (compression == 0) {
                this.rowCounts = null;
                this.rowOffsets = null;
                this.rowDataPosition = input.position();
            } else if (compression == 1) {
                int countSize = version == 2 ? 4 : 2;
                this.rowCounts = new int[height];
                for (int y = 0; y < height; y++) {
                    long value = countSize == 4
                        ? input.readUnsignedInt()
                        : input.readUnsignedShort();
                    if (value < 0 || value > Integer.MAX_VALUE) {
                        throw new IOException("PSD RLE 行长度非法: " + value);
                    }
                    rowCounts[y] = (int) value;
                }
                this.rowDataPosition = input.position();
                this.rowOffsets = new long[height];
                long offset = rowDataPosition;
                for (int y = 0; y < height; y++) {
                    rowOffsets[y] = offset;
                    offset += Math.max(0, rowCounts[y]);
                }
            } else {
                throw new IOException("不支持的 PSD 通道压缩方式: " + compression
                    + "（仅支持 Raw=0 与 PackBits RLE=1）");
            }
        }

        boolean readNextRow(byte[] out) throws IOException {
            if (nextRow >= height) {
                return false;
            }
            readRow(nextRow, out);
            nextRow++;
            return true;
        }

        /** 随机读取第 y 行（RLE 下借助行偏移表直接定位，跳过未采样行无需解压）。 */
        void readRow(int y, byte[] out) throws IOException {
            if (y < 0 || y >= height) {
                Arrays.fill(out, 0, width, (byte) 0);
                return;
            }
            if (compression == 0) {
                long rowStart = rowDataPosition + (long) y * width;
                if (rowStart + width > channelEnd) {
                    throw new IOException("PSD Raw 通道数据被截断");
                }
                input.readFullyAt(rowStart, out, 0, width);
            } else {
                int packed = rowCounts[y];
                if (packed <= 0) {
                    Arrays.fill(out, 0, width, (byte) 0);
                } else {
                    long rowStart = rowOffsets[y];
                    if (rowStart + packed > channelEnd) {
                        throw new IOException("PSD RLE 通道数据被截断");
                    }
                    if (compressed.length < packed) {
                        compressed = new byte[Math.max(packed, compressed.length * 2)];
                    }
                    input.readFullyAt(rowStart, compressed, 0, packed);
                    unpackPackBits(compressed, packed, out, width);
                }
            }
        }

        private static void unpackPackBits(byte[] src, int srcLength,
                                           byte[] dst, int dstLength)
                throws IOException {
            int si = 0;
            int di = 0;
            while (si < srcLength && di < dstLength) {
                int n = src[si++];
                if (n >= 0) {
                    int count = n + 1;
                    if (si + count > srcLength) {
                        count = srcLength - si;
                    }
                    int copy = Math.min(count, dstLength - di);
                    System.arraycopy(src, si, dst, di, copy);
                    si += count;
                    di += copy;
                } else if (n != -128) {
                    if (si >= srcLength) {
                        break;
                    }
                    int count = 1 - n;
                    byte value = src[si++];
                    int fill = Math.min(count, dstLength - di);
                    Arrays.fill(dst, di, di + fill, value);
                    di += fill;
                }
            }
            if (di < dstLength) {
                Arrays.fill(dst, di, dstLength, (byte) 0);
            }
        }

        @Override
        public void close() {
            // PsdInput 由 PsdReader 统一关闭，这里无需释放。
        }
    }

    // ------------------------------------------------------------------
    // Path records
    // ------------------------------------------------------------------

    /**
     * 解析 PSD 路径记录（26 字节/条）：selector(2) + 24 字节。
     * 坐标是 8.24 定点数，且为相对文档尺寸的 0..1 比例值（y, x 顺序）。
     */
    static void parsePathRecords(byte[] data, int startOffset, List<Subpath> out) {
        int offset = startOffset;
        Subpath current = null;
        while (offset + 26 <= data.length) {
            int selector = u16(data, offset);
            if (selector == 0 || selector == 3) {
                int pointCount = u16(data, offset + 2);
                current = new Subpath();
                current.closed = (selector == 0);
                current.expectedKnots = pointCount;
                out.add(current);
                offset += 26;
            } else if (selector == 1 || selector == 2 || selector == 4 || selector == 5) {
                if (current == null) {
                    current = new Subpath();
                    current.closed = (selector == 1 || selector == 2);
                    out.add(current);
                }
                Knot knot = new Knot();
                knot.precedingY = fixed(data, offset + 2);
                knot.precedingX = fixed(data, offset + 6);
                knot.anchorY = fixed(data, offset + 10);
                knot.anchorX = fixed(data, offset + 14);
                knot.leavingY = fixed(data, offset + 18);
                knot.leavingX = fixed(data, offset + 22);
                current.knots.add(knot);
                offset += 26;
            } else if (selector == 6) {
                offset += 26;
            } else if (selector == 7) {
                offset += 26;
            } else if (selector == 8) {
                offset += 26;
            } else {
                break;
            }
        }
    }

    private static int u16(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    private static double fixed(byte[] data, int offset) {
        int value = ((data[offset] & 0xFF) << 24)
            | ((data[offset + 1] & 0xFF) << 16)
            | ((data[offset + 2] & 0xFF) << 8)
            | (data[offset + 3] & 0xFF);
        return value / 16777216.0;
    }

    @Override
    public void close() throws IOException {
        input.close();
    }

    // ------------------------------------------------------------------
    // Data classes
    // ------------------------------------------------------------------

    static final class Header {
        int version;
        int channels;
        int width;
        int height;
        int depth;
        int colorMode;
    }

    static final class ChannelInfo {
        int id;
        long length;
        long offset;
    }

    static final class Layer {
        int index;
        String name = "";
        boolean visible = true;
        int left;
        int top;
        int right;
        int bottom;
        int flags;
        int opacity;
        final List<ChannelInfo> channels = new ArrayList<>();
        byte[] vectorMaskData;

        int width() {
            return right - left;
        }

        int height() {
            return bottom - top;
        }

        ChannelInfo findChannel(int id) {
            for (ChannelInfo channel : channels) {
                if (channel.id == id) {
                    return channel;
                }
            }
            return null;
        }
    }

    static final class Mask {
        final int left;
        final int top;
        final int width;
        final int height;
        final BitSet bits;
        /** 图层是否为彩色照片/卫星图（不适合当海陆二值底图）。 */
        final boolean photographic;

        Mask(int left, int top, int width, int height, BitSet bits,
             boolean photographic) {
            this.left = left;
            this.top = top;
            this.width = width;
            this.height = height;
            this.bits = bits;
            this.photographic = photographic;
        }

        boolean isEmpty() {
            return width <= 0 || height <= 0 || bits.isEmpty();
        }

        boolean get(int x, int y) {
            if (x < 0 || y < 0 || x >= width || y >= height) {
                return false;
            }
            return bits.get(y * width + x);
        }
    }

    /** 降采样后的图层 RGB 网格（0xRRGGBB，-1 表示透明/无数据）。 */
    static final class RgbGrid {
        final int left;
        final int top;
        final int width;
        final int height;
        final int step;
        final int gridWidth;
        final int gridHeight;
        final int[] pixels;

        RgbGrid(int left, int top, int width, int height, int step,
                int gridWidth, int gridHeight, int[] pixels) {
            this.left = left;
            this.top = top;
            this.width = width;
            this.height = height;
            this.step = step;
            this.gridWidth = gridWidth;
            this.gridHeight = gridHeight;
            this.pixels = pixels;
        }

        /** 取画布坐标 (x, y) 所在采样格的 RGB（0xRRGGBB）；越界或无数据返回 -1。 */
        int rgbAt(double canvasX, double canvasY) {
            int lx = (int) Math.floor(canvasX) - left;
            int ly = (int) Math.floor(canvasY) - top;
            if (lx < 0 || ly < 0 || lx >= width || ly >= height) {
                return -1;
            }
            int gx = Math.min(gridWidth - 1, lx / step);
            int gy = Math.min(gridHeight - 1, ly / step);
            return pixels[gy * gridWidth + gx];
        }
    }

    static final class Knot {
        double precedingY;
        double precedingX;
        double anchorY;
        double anchorX;
        double leavingY;
        double leavingX;
    }

    static final class Subpath {
        boolean closed;
        int expectedKnots;
        final List<Knot> knots = new ArrayList<>();
    }

    // ------------------------------------------------------------------
    // Buffered seekable input
    // ------------------------------------------------------------------

    private static final class PsdInput implements Closeable {
        private static final int BUFFER_SIZE = 64 * 1024;

        private final FileChannel channel;
        private final long size;
        private final ByteBuffer buffer = ByteBuffer.allocate(BUFFER_SIZE);
        private long bufferStart = -1;
        private int bufferLength = 0;
        private long position = 0;

        PsdInput(File file) throws IOException {
            this.channel = FileChannel.open(file.toPath(), StandardOpenOption.READ);
            this.size = channel.size();
        }

        long position() {
            return position;
        }

        void seek(long newPosition) throws IOException {
            if (newPosition < 0) {
                throw new IOException("PSD 文件定位越界: " + newPosition);
            }
            this.position = newPosition;
        }

        void skip(long count) throws IOException {
            if (count < 0) {
                return;
            }
            position += count;
            if (position > size) {
                throw new IOException("PSD 文件被截断");
            }
        }

        private void ensure() throws IOException {
            if (position >= bufferStart && position < bufferStart + bufferLength) {
                buffer.position((int) (position - bufferStart));
                return;
            }
            buffer.clear();
            bufferStart = position;
            channel.position(position);
            int read = channel.read(buffer);
            if (read < 0) {
                read = 0;
            }
            bufferLength = read;
            buffer.flip();
        }

        int readUnsignedByte() throws IOException {
            ensure();
            if (bufferLength <= 0) {
                throw new IOException("PSD 文件提前结束");
            }
            int value = buffer.get() & 0xFF;
            position++;
            return value;
        }

        int readUnsignedShort() throws IOException {
            return (readUnsignedByte() << 8) | readUnsignedByte();
        }

        short readShort() throws IOException {
            return (short) readUnsignedShort();
        }

        int readInt() throws IOException {
            return (readUnsignedByte() << 24)
                | (readUnsignedByte() << 16)
                | (readUnsignedByte() << 8)
                | readUnsignedByte();
        }

        long readUnsignedInt() throws IOException {
            return ((long) readInt()) & 0xFFFFFFFFL;
        }

        long readLong() throws IOException {
            long high = readUnsignedInt();
            long low = readUnsignedInt();
            return (high << 32) | low;
        }

        String readAscii(int length) throws IOException {
            if (length <= 0) {
                return "";
            }
            byte[] bytes = new byte[length];
            readFully(bytes, 0, length);
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }

        void readFully(byte[] target, int offset, int length) throws IOException {
            int remaining = length;
            int targetOffset = offset;
            while (remaining > 0) {
                ensure();
                int available = bufferLength - buffer.position();
                if (available <= 0) {
                    throw new IOException("PSD 文件提前结束");
                }
                int take = Math.min(remaining, available);
                buffer.get(target, targetOffset, take);
                targetOffset += take;
                remaining -= take;
                position += take;
            }
        }

        /** 指定文件位置直接读取，不经过顺序读缓冲（用于按行随机采样）。 */
        void readFullyAt(long filePosition, byte[] target, int offset, int length)
                throws IOException {
            if (filePosition < 0 || filePosition + length > size) {
                throw new IOException("PSD 文件定位越界");
            }
            ByteBuffer targetBuffer = ByteBuffer.wrap(target, offset, length);
            long pos = filePosition;
            while (targetBuffer.hasRemaining()) {
                int read = channel.read(targetBuffer, pos);
                if (read < 0) {
                    throw new IOException("PSD 文件提前结束");
                }
                pos += read;
            }
        }

        @Override
        public void close() throws IOException {
            channel.close();
        }
    }
}

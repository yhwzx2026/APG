package plotgenerator.test;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import javax.imageio.ImageIO;

public final class LineInkStats {

    private LineInkStats() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            throw new IllegalArgumentException("image");
        }
        BufferedImage image = ImageIO.read(new File(args[0]));
        int width = image.getWidth();
        int height = image.getHeight();
        int[] pixels = image.getRGB(
            0, 0, width, height, null, 0, width);
        BitSet ink = new BitSet(pixels.length);
        for (int i = 0; i < pixels.length; i++) {
            int rgb = pixels[i] & 0xFFFFFF;
            int r = (rgb >>> 16) & 0xFF;
            int g = (rgb >>> 8) & 0xFF;
            int b = rgb & 0xFF;
            int luminance = (299 * r + 587 * g + 114 * b + 500) / 1000;
            if (luminance <= 96) {
                ink.set(i);
            }
        }
        BitSet visited = new BitSet(pixels.length);
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        int[] sizes = new int[1024];
        int[] minX = new int[1024];
        int[] maxX = new int[1024];
        int[] minY = new int[1024];
        int[] maxY = new int[1024];
        int count = 0;
        for (int seed = ink.nextSetBit(0);
                seed >= 0;
                seed = ink.nextSetBit(seed + 1)) {
            if (visited.get(seed)) continue;
            if (count == sizes.length) {
                sizes = Arrays.copyOf(sizes, sizes.length * 2);
                minX = Arrays.copyOf(minX, minX.length * 2);
                maxX = Arrays.copyOf(maxX, maxX.length * 2);
                minY = Arrays.copyOf(minY, minY.length * 2);
                maxY = Arrays.copyOf(maxY, maxY.length * 2);
            }
            int size = 0;
            int x0 = seed % width;
            int y0 = seed / width;
            int loX = x0;
            int hiX = x0;
            int loY = y0;
            int hiY = y0;
            visited.set(seed);
            queue.clear();
            queue.add(seed);
            while (!queue.isEmpty()) {
                int current = queue.remove();
                int x = current % width;
                int y = current / width;
                size++;
                loX = Math.min(loX, x);
                hiX = Math.max(hiX, x);
                loY = Math.min(loY, y);
                hiY = Math.max(hiY, y);
                for (int dy = -1; dy <= 1; dy++) {
                    int ny = y + dy;
                    if (ny < 0 || ny >= height) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx;
                        if (nx < 0 || nx >= width
                                || (dx == 0 && dy == 0)) {
                            continue;
                        }
                        int next = ny * width + nx;
                        if (ink.get(next) && !visited.get(next)) {
                            visited.set(next);
                            queue.add(next);
                        }
                    }
                }
            }
            sizes[count] = size;
            minX[count] = loX;
            maxX[count] = hiX;
            minY[count] = loY;
            maxY[count] = hiY;
            count++;
        }
        Integer[] order = new Integer[count];
        for (int i = 0; i < count; i++) order[i] = i;
        final int[] componentSizes = sizes;
        Arrays.sort(order, Comparator.comparingInt(i -> componentSizes[i]));
        System.out.println("dimensions=" + width + "x" + height
            + " ink=" + ink.cardinality() + " components=" + count);
        for (int i = 0; i < Math.min(40, count); i++) {
            int c = order[i];
            System.out.printf(
                "small[%d] size=%d bbox=%dx%d at=%d,%d%n",
                i, sizes[c],
                maxX[c] - minX[c] + 1,
                maxY[c] - minY[c] + 1,
                minX[c], minY[c]);
        }
        Arrays.sort(order, Comparator.comparingInt(
            (Integer i) -> componentSizes[i])
            .reversed());
        for (int i = 0; i < Math.min(40, count); i++) {
            int c = order[i];
            System.out.printf(
                "large[%d] size=%d bbox=%dx%d at=%d,%d%n",
                i, sizes[c],
                maxX[c] - minX[c] + 1,
                maxY[c] - minY[c] + 1,
                minX[c], minY[c]);
        }
        if (args.length >= 5) {
            int cropX = Integer.parseInt(args[1]);
            int cropY = Integer.parseInt(args[2]);
            int cropWidth = Integer.parseInt(args[3]);
            int cropHeight = Integer.parseInt(args[4]);
            java.util.Map<Integer, Integer> colors =
                new java.util.HashMap<>();
            int endX = Math.min(width, cropX + cropWidth);
            int endY = Math.min(height, cropY + cropHeight);
            for (int y = Math.max(0, cropY); y < endY; y++) {
                for (int x = Math.max(0, cropX); x < endX; x++) {
                    int rgb = pixels[y * width + x] & 0xFFFFFF;
                    colors.merge(rgb, 1, Integer::sum);
                }
            }
            System.out.println("crop colors:");
            colors.entrySet().stream()
                .sorted((a, b) -> Integer.compare(
                    b.getValue(), a.getValue()))
                .limit(30)
                .forEach(entry -> System.out.printf(
                    "%06X %d%n", entry.getKey(), entry.getValue()));
        }
    }
}

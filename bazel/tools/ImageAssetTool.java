package sgl.bazel.tools;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import javax.imageio.ImageIO;

/** Small, headless image transformer used by SGL Bazel asset rules. */
public final class ImageAssetTool {
    private ImageAssetTool() {}

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        if (args.length == 0) usage();
        switch (args[0]) {
            case "copy":
                copy(args);
                break;
            case "resize":
                resize(args);
                break;
            case "ios-icon":
                iosIcon(args);
                break;
            case "extrude":
                extrude(args);
                break;
            case "atlas":
                TextureAtlasTool.run(args);
                break;
            default:
                usage();
        }
    }

    private static void copy(String[] args) throws IOException {
        if (args.length != 3) usage();
        File output = new File(args[2]);
        File parent = output.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Could not create output directory: " + parent);
        }
        Files.copy(new File(args[1]).toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static void resize(String[] args) throws IOException {
        if (args.length != 4) usage();
        BufferedImage source = read(args[1]);
        int percent = Integer.parseInt(args[2]);
        if (percent <= 0) throw new IllegalArgumentException("Resize percentage must be positive");
        int width = Math.max(1, Math.round(source.getWidth() * percent / 100f));
        int height = Math.max(1, Math.round(source.getHeight() * percent / 100f));
        BufferedImage output = new BufferedImage(width, height, imageType(source));
        Graphics2D graphics = output.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        write(output, args[3]);
    }

    private static void iosIcon(String[] args) throws IOException {
        if (args.length != 4) usage();
        // ImageIO picks a decoder by content, so a JPEG named .png would be read, compression artifacts included.
        if (!isPng(args[1])) throw new IllegalArgumentException("iOS app icon source must be a PNG image: " + args[1]);
        BufferedImage source = read(args[1]);
        if (source.getWidth() != 1024 || source.getHeight() != 1024) {
            throw new IllegalArgumentException(
                "iOS app icon source must be 1024x1024, but it is " + source.getWidth() + "x" + source.getHeight() + ": " + args[1]
            );
        }
        if (source.getColorModel().hasAlpha()) {
            throw new IllegalArgumentException("iOS app icon source must not contain an alpha channel: " + args[1]);
        }
        int size = Integer.parseInt(args[2]);
        if (size <= 0 || size > 1024) throw new IllegalArgumentException("Invalid iOS app icon size: " + size);
        write(shrink(source, size), args[3]);
    }

    /**
     * Shrinks a square image to size x size, where each pixel has the average light of all the source pixels it covers.
     * The interpolations of Graphics2D only read the few pixels around a point, and lose thin lines at the size of an icon.
     */
    private static BufferedImage shrink(BufferedImage source, int size) {
        int sourceSize = source.getWidth();
        // Drawn rather than read with getRGB, which changes the values of a grayscale image.
        BufferedImage rgb = new BufferedImage(sourceSize, sourceSize, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = rgb.createGraphics();
        try {
            graphics.drawImage(source, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        int[] pixels = rgb.getRGB(0, 0, sourceSize, sourceSize, null, 0, sourceSize);

        BufferedImage output = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        long area = (long) sourceSize * sourceSize;
        double[] light = new double[256];
        for (int value = 0; value < light.length; value++) light[value] = light(value);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                double red = 0, green = 0, blue = 0;
                // In units of 1/size of a source pixel, so that partly covered pixels have whole weights.
                for (int sourceY = y * sourceSize / size; sourceY * size < (y + 1) * sourceSize; sourceY++) {
                    int height = overlap(sourceY, size, y, sourceSize);
                    for (int sourceX = x * sourceSize / size; sourceX * size < (x + 1) * sourceSize; sourceX++) {
                        long weight = (long) height * overlap(sourceX, size, x, sourceSize);
                        int pixel = pixels[sourceY * sourceSize + sourceX];
                        red += weight * light[pixel >> 16 & 0xff];
                        green += weight * light[pixel >> 8 & 0xff];
                        blue += weight * light[pixel & 0xff];
                    }
                }
                output.setRGB(x, y, srgb(red / area) << 16 | srgb(green / area) << 8 | srgb(blue / area));
            }
        }
        return output;
    }

    /** The length shared by the index-th interval of one length and the otherIndex-th interval of another. */
    private static int overlap(int index, int length, int otherIndex, int otherLength) {
        return Math.min((index + 1) * length, (otherIndex + 1) * otherLength) - Math.max(index * length, otherIndex * otherLength);
    }

    /** The light of an sRGB value, from 0 to 1: the values themselves are not in proportion to it. */
    static double light(int value) {
        double v = value / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    /** The sRGB value with a light from 0 to 1. */
    private static int srgb(double light) {
        double v = light <= 0.0031308 ? light * 12.92 : 1.055 * Math.pow(light, 1 / 2.4) - 0.055;
        return (int) Math.round(v * 255);
    }

    private static void extrude(String[] args) throws IOException {
        if (args.length != 11) usage();
        BufferedImage source = read(args[1]);
        String outputPath = args[2];
        int tileWidth = Integer.parseInt(args[3]);
        int tileHeight = Integer.parseInt(args[4]);
        int columns = Integer.parseInt(args[5]);
        int tileCount = Integer.parseInt(args[6]);
        int margin = Integer.parseInt(args[7]);
        int spacing = Integer.parseInt(args[8]);
        int extrusion = Integer.parseInt(args[9]);
        boolean transparent = Boolean.parseBoolean(args[10]);
        if (tileWidth <= 0 || tileHeight <= 0 || columns <= 0 || tileCount < 0 || extrusion < 0) {
            throw new IllegalArgumentException("Invalid tile extrusion dimensions");
        }

        int rows = (tileCount + columns - 1) / columns;
        int outputTileWidth = tileWidth + 2 * extrusion;
        int outputTileHeight = tileHeight + 2 * extrusion;
        int type = transparent ? BufferedImage.TYPE_INT_ARGB : imageType(source);
        BufferedImage output = new BufferedImage(columns * outputTileWidth, rows * outputTileHeight, type);

        for (int tile = 0; tile < tileCount; tile++) {
            int sourceRow = tile / columns;
            int sourceColumn = tile % columns;
            int sourceX = margin + sourceColumn * (tileWidth + spacing);
            int sourceY = margin + sourceRow * (tileHeight + spacing);
            if (sourceX < 0 || sourceY < 0 || sourceX + tileWidth > source.getWidth() || sourceY + tileHeight > source.getHeight()) {
                throw new IllegalArgumentException("Tile " + tile + " lies outside the source image");
            }
            int destinationX = sourceColumn * outputTileWidth;
            int destinationY = sourceRow * outputTileHeight;
            for (int y = -extrusion; y < tileHeight + extrusion; y++) {
                int clampedY = Math.max(0, Math.min(tileHeight - 1, y));
                for (int x = -extrusion; x < tileWidth + extrusion; x++) {
                    int clampedX = Math.max(0, Math.min(tileWidth - 1, x));
                    output.setRGB(
                        destinationX + x + extrusion,
                        destinationY + y + extrusion,
                        source.getRGB(sourceX + clampedX, sourceY + clampedY)
                    );
                }
            }
        }
        write(output, outputPath);
    }

    private static boolean isPng(String path) throws IOException {
        byte[] signature = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
        try (InputStream input = Files.newInputStream(Path.of(path))) {
            return Arrays.equals(input.readNBytes(signature.length), signature);
        }
    }

    private static BufferedImage read(String path) throws IOException {
        BufferedImage image = ImageIO.read(new File(path));
        if (image == null) throw new IOException("Unsupported image format: " + path);
        return image;
    }

    private static void write(BufferedImage image, String path) throws IOException {
        File output = new File(path);
        File parent = output.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Could not create output directory: " + parent);
        }
        String extension = extension(output.getName());
        if (!ImageIO.write(image, extension, output)) {
            throw new IOException("No ImageIO writer for ." + extension + " output: " + path);
        }
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return "png";
        String extension = name.substring(dot + 1).toLowerCase();
        return extension.equals("jpeg") ? "jpg" : extension;
    }

    private static int imageType(BufferedImage image) {
        return image.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
    }

    private static void usage() {
        throw new IllegalArgumentException(
            "Usage: copy <input> <output> | resize <input> <percent> <output> | ios-icon <input> <size> <output> | " +
            "extrude <input> <output> <tileWidth> <tileHeight> <columns> <tileCount> <margin> <spacing> <extrusion> <transparent> | " +
            "atlas <config>"
        );
    }
}

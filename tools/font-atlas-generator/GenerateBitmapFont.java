import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.font.LineMetrics;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.TreeSet;
import javax.imageio.ImageIO;

/** Makes the picture and the description of an sgl.BitmapFont from a font file:
  * {@code java GenerateBitmapFont.java font.ttf size out.png out.txt [file with the characters wanted]}.
  * Latin 1 and common punctuation are always there.
  */
public final class GenerateBitmapFont {
  public static void main(String[] args) throws Exception {
    float size = Float.parseFloat(args[1]);
    Font font = Font.createFont(Font.TRUETYPE_FONT, new File(args[0])).deriveFont(size);
    TreeSet<Integer> wanted = new TreeSet<>();
    for (int c = 32; c < 127; c++) wanted.add(c);
    for (int c = 161; c < 256; c++) wanted.add(c);
    "–—‘’“”…×Œœ".codePoints().forEach(wanted::add);
    for (int i = 4; i < args.length; i++)
      new String(Files.readAllBytes(new File(args[i]).toPath()), StandardCharsets.UTF_8).codePoints().filter(c -> c > 32).forEach(wanted::add);
    wanted.removeIf(c -> !font.canDisplay(c));

    FontRenderContext context = new FontRenderContext(null, true, true);
    int width = 256;
    while ((long) width * width < wanted.size() * size * size * 1.1) width *= 2;
    StringBuilder lines = new StringBuilder();
    int x = 1, y = 1, row = 0;
    BufferedImage image = new BufferedImage(width, width * 2, BufferedImage.TYPE_INT_ARGB);
    Graphics2D g = image.createGraphics();
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    g.setColor(Color.WHITE);
    for (int c : wanted) {
      GlyphVector v = font.createGlyphVector(context, Character.toChars(c));
      Rectangle b = v.getPixelBounds(context, 0, 0);
      int w = b.isEmpty() ? 0 : b.width + 2, h = b.isEmpty() ? 0 : b.height + 2;
      if (x + w + 2 > width) { x = 1; y += row + 2; row = 0; }
      if (w > 0) g.drawGlyphVector(v, x + 1 - b.x, y + 1 - b.y);
      lines.append(c).append(' ').append(x).append(' ').append(y).append(' ').append(w).append(' ').append(h).append(' ')
          .append(b.isEmpty() ? 0 : b.x - 1).append(' ').append(b.isEmpty() ? 0 : b.y - 1).append(' ').append(v.getGlyphMetrics(0).getAdvanceX()).append('\n');
      x += w + 2;
      row = Math.max(row, h);
    }
    g.dispose();
    int used = y + row + 2, height = 64;
    while (height < used) height *= 2;
    if (height > image.getHeight()) throw new IllegalStateException("The glyphs do not fit");
    // White all over, so that nothing dark comes in when it is drawn smaller.
    BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
    for (int j = 0; j < height; j++) for (int i = 0; i < width; i++) result.setRGB(i, j, (image.getRGB(i, j) & 0xff000000) | 0xffffff);
    ImageIO.write(result, "png", new File(args[2]));
    LineMetrics m = font.getLineMetrics("Hg", context);
    String head = size + " " + m.getAscent() + " " + m.getHeight() + " " + width + " " + height + "\n";
    Files.write(new File(args[3]).toPath(), (head + lines).getBytes(StandardCharsets.UTF_8));
    System.out.println(wanted.size() + " glyphs, " + width + "x" + height);
  }
}

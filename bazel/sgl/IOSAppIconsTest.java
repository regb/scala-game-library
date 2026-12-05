import java.awt.image.BufferedImage;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.imageio.ImageIO;

public final class IOSAppIconsTest {
  public static void main(String[] args) throws Exception {
    Map<String, Integer> expected = new LinkedHashMap<>();
    expected.put("AppIcon-20.png", 20);
    expected.put("AppIcon-20@2x.png", 40);
    expected.put("AppIcon-20@3x.png", 60);
    expected.put("AppIcon-29.png", 29);
    expected.put("AppIcon-29@2x.png", 58);
    expected.put("AppIcon-29@3x.png", 87);
    expected.put("AppIcon-40.png", 40);
    expected.put("AppIcon-40@2x.png", 80);
    expected.put("AppIcon-40@3x.png", 120);
    expected.put("AppIcon-60@2x.png", 120);
    expected.put("AppIcon-60@3x.png", 180);
    expected.put("AppIcon-76.png", 76);
    expected.put("AppIcon-76@2x.png", 152);
    expected.put("AppIcon-83.5@2x.png", 167);
    expected.put("AppIcon-1024.png", 1024);

    if (args.length != expected.size()) {
      throw new AssertionError("Expected " + expected.size() + " icon paths, got " + args.length);
    }
    for (String path : args) {
      File file = new File(path);
      Integer size = expected.remove(file.getName());
      if (size == null) throw new AssertionError("Unexpected icon " + file.getName());
      BufferedImage image = ImageIO.read(file);
      if (image == null) throw new AssertionError("Could not decode " + path);
      if (image.getWidth() != size || image.getHeight() != size) {
        throw new AssertionError(file.getName() + " is " + image.getWidth() + "x" + image.getHeight() + ", expected " + size + "x" + size);
      }
      if (image.getColorModel().hasAlpha()) throw new AssertionError(file.getName() + " contains alpha");
    }
    if (!expected.isEmpty()) throw new AssertionError("Missing icons: " + expected.keySet());
  }
}

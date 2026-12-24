import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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

    Map<String, Integer> sizes = Map.copyOf(expected);

    if (args.length != expected.size() + 1) {
      throw new AssertionError("Expected " + expected.size() + " icon paths and Contents.json, got " + args.length);
    }
    File contents = null;
    for (String path : args) {
      File file = new File(path);
      if (!file.getParentFile().getName().equals("AppIcon.appiconset")) throw new AssertionError(path + " is not in AppIcon.appiconset");
      if (file.getName().equals("Contents.json")) {
        contents = file;
        continue;
      }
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
    if (contents == null) throw new AssertionError("Missing Contents.json");
    checkContents(Files.readString(contents.toPath()), sizes);
  }

  /** Each entry has to match the pixels of its file, and each file has to be used, or actool warns about it. */
  private static void checkContents(String json, Map<String, Integer> sizes) {
    Set<String> entries = new HashSet<>();
    Set<String> used = new HashSet<>();
    Matcher images = Pattern.compile("\\{[^{}]*\"filename\"[^{}]*\\}").matcher(json);
    while (images.find()) {
      String image = images.group();
      String filename = field(image, "filename");
      String size = field(image, "size");
      String scale = field(image, "scale");
      double points = Double.parseDouble(size.substring(0, size.indexOf('x')));
      int pixels = (int) Math.round(points * Integer.parseInt(scale.replace("x", "")));
      if (!Integer.valueOf(pixels).equals(sizes.get(filename))) throw new AssertionError("Wrong size in " + image);
      if (!entries.add(field(image, "idiom") + " " + size + " " + scale)) throw new AssertionError("Duplicate entry " + image);
      used.add(filename);
    }
    if (!used.equals(sizes.keySet())) throw new AssertionError("Contents.json only uses " + used);
    // 8 for the iPhone, 9 for the iPad, and the App Store.
    if (entries.size() != 18) throw new AssertionError("Expected 18 entries, got " + entries);
  }

  private static String field(String image, String name) {
    Matcher matcher = Pattern.compile("\"" + name + "\": *\"([^\"]*)\"").matcher(image);
    if (!matcher.find()) throw new AssertionError("Missing " + name + " in " + image);
    return matcher.group(1);
  }
}

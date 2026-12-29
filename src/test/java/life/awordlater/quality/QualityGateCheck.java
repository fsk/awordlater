package life.awordlater.quality;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public final class QualityGateCheck {

  private static final Pattern SKIPPED = Pattern.compile("Skipped: ([1-9][0-9]*)");

  private QualityGateCheck() {}

  public static void main(String[] args) throws Exception {
    if (args.length != 1) {
      fail("Usage: QualityGateCheck <build-directory>");
    }
    Path build = Path.of(args[0]);
    requireNonEmpty(build.resolve("jacoco-unit.exec"), "JaCoCo unit execution data");
    requireNonEmpty(build.resolve("jacoco-integration.exec"), "JaCoCo integration execution data");
    requireNonEmpty(build.resolve("jacoco-merged.exec"), "JaCoCo merged execution data");
    Path report = build.resolve("site/jacoco-merged/jacoco.xml");
    if (!Files.isRegularFile(report) || Files.size(report) == 0) {
      fail("Missing merged JaCoCo XML report: target/site/jacoco-merged/jacoco.xml");
    }
    requireCoverageCounters(report);
    requireNoSkippedTests(build.resolve("surefire-reports"), "unit");
    requireNoSkippedTests(build.resolve("failsafe-reports"), "integration");
  }

  private static void requireNonEmpty(Path file, String label) throws IOException {
    if (!Files.isRegularFile(file)) {
      fail("Missing " + label + ": " + file);
    }
    if (Files.size(file) == 0) {
      fail("Empty " + label + ": " + file);
    }
  }

  private static void requireCoverageCounters(Path report) throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setValidating(false);
    factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
    Document document = factory.newDocumentBuilder().parse(report.toFile());
    NodeList counters = document.getDocumentElement().getElementsByTagName("counter");
    boolean line = false;
    boolean branch = false;
    for (int index = 0; index < counters.getLength(); index++) {
      Element counter = (Element) counters.item(index);
      if (counter.getParentNode() != document.getDocumentElement()) {
        continue;
      }
      int covered = Integer.parseInt(counter.getAttribute("covered"));
      if ("LINE".equals(counter.getAttribute("type")) && covered > 0) {
        line = true;
      }
      if ("BRANCH".equals(counter.getAttribute("type")) && covered > 0) {
        branch = true;
      }
    }
    if (!line || !branch) {
      fail("Merged JaCoCo report is missing meaningful LINE or BRANCH counters: " + report);
    }
  }

  private static void requireNoSkippedTests(Path reports, String kind) throws IOException {
    if (!Files.isDirectory(reports)) {
      fail("Missing " + kind + " test reports: " + reports);
    }
    try (Stream<Path> files = Files.list(reports)) {
      for (Path file :
          files.filter(path -> path.getFileName().toString().endsWith(".txt")).toList()) {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        Matcher matcher = SKIPPED.matcher(text);
        if (matcher.find()) {
          fail("Unexpected skipped " + kind + " tests in " + file + ": " + matcher.group());
        }
      }
    }
  }

  private static void fail(String message) {
    throw new IllegalStateException(message);
  }
}

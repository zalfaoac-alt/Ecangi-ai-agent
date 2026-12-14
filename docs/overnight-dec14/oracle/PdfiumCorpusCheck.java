import java.nio.file.Path;

/** Test-only JVM launcher for the independent native PDFium Python binding. */
class PdfiumCorpusCheck {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            throw new IllegalArgumentException("Usage: java oracle/PdfiumCorpusCheck.java <python-executable>");
        }
        var script = Path.of("oracle", "pdfium_corpus_check.py").toAbsolutePath();
        var process = new ProcessBuilder(args[0], "-X", "utf8", script.toString())
                .inheritIO().start();
        int exit = process.waitFor();
        if (exit != 0) {
            throw new AssertionError("PDFium corpus check failed: " + exit);
        }
    }
}

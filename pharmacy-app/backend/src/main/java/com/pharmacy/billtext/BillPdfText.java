package com.pharmacy.billtext;

import com.pharmacy.billtext.BillOcr.Word;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/** A PDF made by a computer already holds its text, so nothing is recognised: its own words are only put into their columns. */
final class BillPdfText {
    private static final int WIDTH = 3200;

    private BillPdfText() {}

    /** The whole text comes with the first page; the tables with the page they stand on. */
    static List<BillOcr.Read> read(BillOcr ocr, byte[] bytes, String text) {
        List<BillOcr.Read> out = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            PDFRenderer renderer = new PDFRenderer(doc);
            for (int i = 0; i < doc.getNumberOfPages(); i++) {
                float scale = WIDTH / doc.getPage(i).getCropBox().getWidth();
                BufferedImage image = renderer.renderImage(i, scale, ImageType.GRAY);
                BillTable table = null;
                try {
                    table = BillTable.read(ocr, BillPage.of(image), words(doc, i, scale), true);
                } catch (IndexOutOfBoundsException | IllegalArgumentException | ArithmeticException e) {
                    // an unusual layout: the text below is still complete
                }
                out.add(new BillOcr.Read(i == 0 ? text : "", table));
            }
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException("This PDF could not be read.", e);
        }
    }

    private static List<Word> words(PDDocument doc, int page, float scale) throws IOException {
        List<Word> out = new ArrayList<>();
        PDFTextStripper stripper = new PDFTextStripper() {
            private int line;

            @Override
            protected void writeString(String ignored, List<TextPosition> letters) {
                StringBuilder word = new StringBuilder();
                TextPosition first = null, last = null;
                for (TextPosition t : letters) {
                    boolean space = t.getUnicode() == null || t.getUnicode().isBlank();
                    if (space || last != null && t.getXDirAdj() - last.getXDirAdj() - last.getWidthDirAdj() > t.getFontSizeInPt() * 0.25) {
                        add(word, first, last);
                        first = null;
                    }
                    if (space) {
                        last = null;
                        continue;
                    }
                    if (first == null) first = t;
                    word.append(t.getUnicode());
                    last = t;
                }
                add(word, first, last);
            }

            private void add(StringBuilder word, TextPosition a, TextPosition b) {
                if (word.isEmpty() || a == null || b == null) return;
                out.add(new Word(word.toString(), (int) (a.getXDirAdj() * scale), (int) ((a.getYDirAdj() - a.getHeightDir()) * scale),
                        (int) ((b.getXDirAdj() + b.getWidthDirAdj()) * scale), (int) (a.getYDirAdj() * scale), 100, line));
                word.setLength(0);
            }

            @Override
            protected void writeLineSeparator() {
                line++;
            }
        };
        stripper.setSortByPosition(true);
        stripper.setStartPage(page + 1);
        stripper.setEndPage(page + 1);
        stripper.getText(doc);
        return out;
    }
}

package br.com.viriato.rpa;

import java.io.IOException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

/** Extrai o texto de um PDF com o Apache PDFBox. PDF protegido, corrompido ou só de imagem devolve {@code null} ou texto vazio. */
final class TextoPdf {
    private static final int MAX_PAGINAS = 30;

    private TextoPdf() {}

    static String extrair(byte[] pdf) {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDFTextStripper s = new PDFTextStripper();
            s.setSortByPosition(true);
            s.setEndPage(MAX_PAGINAS);
            return s.getText(doc);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}

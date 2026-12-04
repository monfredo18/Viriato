package br.com.viriato.matriz;

import br.com.viriato.matriz.EnumsMatriz.Semaforo;
import br.com.viriato.matriz.MatrizOperacionalService.Celula;
import br.com.viriato.matriz.MatrizOperacionalService.Linha;
import br.com.viriato.matriz.MatrizOperacionalService.Matriz;
import br.com.viriato.comum.Datas;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

/** Gera o .xlsx de um recorte da matriz: cabeçalho e colunas de identificação congelados, filtro automático e as cores do semáforo. */
@Component
public class ExportadorMatriz {
    static final String[] FIXAS = {"Cód.", "Grupo Econômico", "Cliente", "Regime (TRIB)", "CNPJ", "Responsável"};
    static final String[] ETAPAS_ANUAIS = {"Situação", "Arquivo Gerado", "Transmitida", "Nº Recibo", "Certificado", "Conferência", "Situação fiscal"};

    public byte[] gerar(Matriz m) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            String nome = m.visao().nome().replaceAll("[\\\\/?*\\[\\]:]", " ");
            Sheet ws = wb.createSheet((nome + " " + m.ano()).substring(0, Math.min(31, (nome + " " + m.ano()).length())));
            Map<Semaforo, CellStyle> estilos = estilos(wb);
            CellStyle cab = wb.createCellStyle();
            Font negrito = wb.createFont();
            negrito.setBold(true);
            cab.setFont(negrito);
            cab.setFillForegroundColor(new XSSFColor(new byte[]{(byte) 0xDD, (byte) 0xE3, (byte) 0xEE}, null));
            cab.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            cab.setAlignment(HorizontalAlignment.CENTER);
            boolean anual = "ANUAL".equals(m.visao().tipo());
            Row h = ws.createRow(0);
            int col = 0;
            for (String t : FIXAS) celula(h, col++, t, cab);
            if (anual) for (String t : ETAPAS_ANUAIS) celula(h, col++, t, cab);
            else for (var c : m.colunas()) celula(h, col++, c.rotulo() + "/" + m.ano(), cab);
            int total = col;
            int r = 1;
            for (Linha l : m.linhas()) {
                Row row = ws.createRow(r++);
                int c = 0;
                celula(row, c++, l.codigo(), null);
                celula(row, c++, l.grupo(), null);
                celula(row, c++, l.nome(), null);
                celula(row, c++, l.regime(), null);
                celula(row, c++, formatarCnpj(l.cnpj()), null);
                celula(row, c++, l.responsavel(), null);
                if (anual) {
                    Celula cel = l.celulas().values().stream().findFirst().orElse(null);
                    var cp = cel == null ? null : cel.checkpoint();
                    CellStyle cor = cel == null ? null : estilos.get(cel.semaforo());
                    celula(row, c++, cel == null ? null : cel.rotulo(), cor);
                    celula(row, c++, cp == null || cp.etapaArquivo() == null ? null : cp.etapaArquivo().name(), null);
                    celula(row, c++, cp == null || cp.dataTransmissao() == null ? null : cp.dataTransmissao().format(Datas.DATA), null);
                    celula(row, c++, cp == null ? null : cp.numeroRecibo(), null);
                    celula(row, c++, cp == null || cp.tipoCertificado() == null ? null : cp.tipoCertificado().name(), null);
                    celula(row, c++, cp == null || cp.dataConferencia() == null ? null : cp.dataConferencia().format(Datas.DATA) + (cp.conferidoPorNome() == null ? "" : " — " + cp.conferidoPorNome()), null);
                    celula(row, c++, cp == null ? null : cp.situacaoFiscalResumo(), null);
                } else {
                    for (var coluna : m.colunas()) {
                        Celula cel = l.celulas().get(coluna.mes());
                        celula(row, c++, cel == null || cel.semaforo() == Semaforo.SEM_INICIO && cel.processoId() == null ? null : cel.rotulo(), cel == null ? null : estilos.get(cel.semaforo()));
                    }
                }
            }
            ws.createFreezePane(FIXAS.length, 1);
            if (!m.linhas().isEmpty()) ws.setAutoFilter(new CellRangeAddress(0, m.linhas().size(), 0, total - 1));
            for (int i = 0; i < total; i++) ws.setColumnWidth(i, i == 2 ? 11000 : i == 1 || i == 5 ? 5200 : i < 5 ? 4200 : 4600);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Falha ao gerar a planilha", e);
        }
    }

    private static Map<Semaforo, CellStyle> estilos(Workbook wb) {
        Map<Semaforo, CellStyle> out = new EnumMap<>(Semaforo.class);
        String[][] cores = {{"VERDE", "C6EFCE"}, {"AMARELO", "FFEB9C"}, {"VERMELHO", "FFC7CE"}, {"CINZA", "D9D2E9"}};
        for (String[] c : cores) {
            CellStyle s = wb.createCellStyle();
            s.setFillForegroundColor(new XSSFColor(new byte[]{(byte) Integer.parseInt(c[1].substring(0, 2), 16), (byte) Integer.parseInt(c[1].substring(2, 4), 16), (byte) Integer.parseInt(c[1].substring(4, 6), 16)}, null));
            s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            s.setAlignment(HorizontalAlignment.CENTER);
            out.put(Semaforo.valueOf(c[0]), s);
        }
        return out;
    }

    private static void celula(Row row, int col, String valor, CellStyle estilo) {
        Cell c = row.createCell(col);
        if (valor != null) c.setCellValue(valor);
        if (estilo != null) c.setCellStyle(estilo);
    }

    static String formatarCnpj(String c) {
        if (c == null) return null;
        String d = c.replaceAll("\\D", "");
        return d.length() == 14 ? d.substring(0, 2) + "." + d.substring(2, 5) + "." + d.substring(5, 8) + "/" + d.substring(8, 12) + "-" + d.substring(12) : c;
    }
}

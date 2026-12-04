package br.com.viriato.conciliacao;

import br.com.viriato.seguranca.UsuarioLogado;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

/** Exporta a conciliação do período em .xlsx (resumo, lançamentos e notas sem lançamento, com cabeçalho congelado) ou .csv. */
@Component
public class ExportadorConciliacao {
    private final ConciliacaoService servico;

    public ExportadorConciliacao(ConciliacaoService servico) { this.servico = servico; }

    public byte[] xlsx(UsuarioLogado quem, Long clienteId, int ano, Integer mes) {
        ConciliacaoService.Resumo r = servico.resumo(quem, clienteId, ano, mes);
        List<ConciliacaoService.LancDto> ls = servico.todosParaExportar(quem, clienteId, ano, mes);
        List<ConciliacaoService.NotaRef> livres = servico.notasSemLancamento(quem, clienteId, ano, mes);
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle cab = estilo(wb, null, true);
            CellStyle dinheiro = wb.createCellStyle(); dinheiro.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));
            CellStyle data = wb.createCellStyle(); data.setDataFormat(wb.createDataFormat().getFormat("dd/mm/yyyy"));
            CellStyle verde = estilo(wb, new byte[]{(byte) 0xC6, (byte) 0xEF, (byte) 0xCE}, false), amarelo = estilo(wb, new byte[]{(byte) 0xFF, (byte) 0xEB, (byte) 0x9C}, false), cinza = estilo(wb, new byte[]{(byte) 0xD9, (byte) 0xD2, (byte) 0xE9}, false);

            Sheet s1 = wb.createSheet("Resumo");
            String[][] linhas = {
                {"Empresa", texto(servico.nomeEmpresa(quem, clienteId))}, {"Período", (mes == null ? "" : String.format("%02d/", mes)) + ano},
                {"Créditos no extrato", r.creditos().toPlainString()}, {"Débitos no extrato", r.debitos().toPlainString()},
                {"Notas de saída", r.notasSaida().toPlainString()}, {"Notas de entrada", r.notasEntrada().toPlainString()},
                {"Diferença (saídas − créditos)", r.diferencaSaidasCreditos().toPlainString()},
                {"Lançamentos conciliados", String.valueOf(r.conciliados())}, {"Lançamentos pendentes", String.valueOf(r.pendentes())}, {"Lançamentos ignorados", String.valueOf(r.ignorados())},
                {"Valor pendente", r.valorPendente().toPlainString()}, {"Notas sem lançamento", String.valueOf(r.notasSemLancamento())}};
            for (int i = 0; i < linhas.length; i++) { Row row = s1.createRow(i); row.createCell(0).setCellValue(linhas[i][0]); row.createCell(1).setCellValue(linhas[i][1]); }
            s1.setColumnWidth(0, 12000); s1.setColumnWidth(1, 9000);

            Sheet s2 = wb.createSheet("Lançamentos");
            cabecalho(s2, cab, "Data", "Valor", "Descrição", "Situação", "Nota", "Emissão da nota", "Valor da nota", "Contraparte", "Chave de acesso", "Critério");
            int i = 1;
            for (ConciliacaoService.LancDto l : ls) {
                Row row = s2.createRow(i++);
                Cell c0 = row.createCell(0); c0.setCellValue(java.sql.Date.valueOf(l.data())); c0.setCellStyle(data);
                Cell c1 = row.createCell(1); c1.setCellValue(l.valor().doubleValue()); c1.setCellStyle(dinheiro);
                row.createCell(2).setCellValue(texto(l.descricao()));
                Cell sit = row.createCell(3); sit.setCellValue(l.status().name());
                sit.setCellStyle(l.status() == ExtratoLancamento.Status.CONCILIADO ? verde : l.status() == ExtratoLancamento.Status.PENDENTE ? amarelo : cinza);
                if (l.nota() != null) {
                    row.createCell(4).setCellValue(texto(l.nota().numero()));
                    Cell e = row.createCell(5); if (l.nota().emissao() != null) { e.setCellValue(java.sql.Date.valueOf(l.nota().emissao())); e.setCellStyle(data); }
                    Cell v = row.createCell(6); if (l.nota().valor() != null) { v.setCellValue(l.nota().valor().doubleValue()); v.setCellStyle(dinheiro); }
                    row.createCell(7).setCellValue(texto(l.nota().contraparte())); row.createCell(8).setCellValue(texto(l.nota().chave()));
                }
                row.createCell(9).setCellValue(texto(l.criterio()));
            }
            congelar(s2, 10, i);

            Sheet s3 = wb.createSheet("Notas sem lançamento");
            cabecalho(s3, cab, "Tipo", "Número", "Série", "Emissão", "Valor", "Contraparte", "Chave de acesso");
            int j = 1;
            for (ConciliacaoService.NotaRef n : livres) {
                Row row = s3.createRow(j++);
                row.createCell(0).setCellValue(texto(n.tipo())); row.createCell(1).setCellValue(texto(n.numero())); row.createCell(2).setCellValue(texto(n.serie()));
                Cell e = row.createCell(3); if (n.emissao() != null) { e.setCellValue(java.sql.Date.valueOf(n.emissao())); e.setCellStyle(data); }
                Cell v = row.createCell(4); if (n.valor() != null) { v.setCellValue(n.valor().doubleValue()); v.setCellStyle(dinheiro); }
                row.createCell(5).setCellValue(texto(n.contraparte())); row.createCell(6).setCellValue(texto(n.chave()));
            }
            congelar(s3, 7, j);
            wb.write(out);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Falha ao gerar a planilha", e);
        }
    }

    /** CSV com ponto e vírgula, BOM (o Excel abre com acentos) e proteção contra fórmula injetada. */
    public byte[] csv(UsuarioLogado quem, Long clienteId, int ano, Integer mes) {
        StringBuilder b = new StringBuilder("﻿").append("Data;Valor;Descrição;Situação;Nota;Contraparte;Critério\r\n");
        for (ConciliacaoService.LancDto l : servico.todosParaExportar(quem, clienteId, ano, mes)) {
            b.append(String.format("%02d/%02d/%d", l.data().getDayOfMonth(), l.data().getMonthValue(), l.data().getYear())).append(';')
             .append(l.valor().toPlainString().replace('.', ',')).append(';').append(csv(l.descricao())).append(';').append(l.status()).append(';')
             .append(csv(l.nota() == null ? "" : l.nota().numero())).append(';').append(csv(l.nota() == null ? "" : l.nota().contraparte())).append(';').append(csv(l.criterio())).append("\r\n");
        }
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }

    static String csv(String v) {
        String t = v == null ? "" : v.replace("\r", " ").replace("\n", " ");
        if (!t.isEmpty() && "=+-@\t".indexOf(t.charAt(0)) >= 0) t = "'" + t;   // não deixa a planilha executar fórmula vinda do extrato
        return t.contains(";") || t.contains("\"") ? "\"" + t.replace("\"", "\"\"") + "\"" : t;
    }

    /** Texto de célula: o mesmo cuidado com fórmulas. */
    private static String texto(String v) {
        String t = v == null ? "" : v;
        return !t.isEmpty() && "=+-@\t".indexOf(t.charAt(0)) >= 0 ? "'" + t : t;
    }

    private static CellStyle estilo(XSSFWorkbook wb, byte[] rgb, boolean negrito) {
        CellStyle st = wb.createCellStyle();
        if (rgb != null) { ((org.apache.poi.xssf.usermodel.XSSFCellStyle) st).setFillForegroundColor(new XSSFColor(rgb, null)); st.setFillPattern(FillPatternType.SOLID_FOREGROUND); }
        if (negrito) { Font f = wb.createFont(); f.setBold(true); st.setFont(f); }
        return st;
    }

    private static void cabecalho(Sheet s, CellStyle st, String... nomes) {
        Row r = s.createRow(0);
        for (int i = 0; i < nomes.length; i++) { Cell c = r.createCell(i); c.setCellValue(nomes[i]); c.setCellStyle(st); s.setColumnWidth(i, i == 2 || i == 8 || i == 6 ? 9000 : 4500); }
    }

    private static void congelar(Sheet s, int colunas, int linhas) {
        s.createFreezePane(0, 1);
        s.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0, Math.max(0, linhas - 1), 0, colunas - 1));
    }
}

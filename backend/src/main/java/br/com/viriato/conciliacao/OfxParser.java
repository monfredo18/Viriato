package br.com.viriato.conciliacao;

import br.com.viriato.comum.NegocioException;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lê extratos OFX (versão 1, SGML, e versão 2, XML) só com expressões regulares: nenhum analisador de XML é usado, então
 * não há como uma entidade externa (XXE) ser resolvida. Limites de tamanho e de quantidade protegem a memória.
 */
final class OfxParser {
    static final int MAX_BYTES = 5 * 1024 * 1024;
    static final int MAX_LANCAMENTOS = 20_000;
    private static final Pattern BLOCO = Pattern.compile("<STMTTRN>(.*?)(?=</STMTTRN>|<STMTTRN>|</BANKTRANLIST>|$)", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final DateTimeFormatter DIA = DateTimeFormatter.BASIC_ISO_DATE;

    record Lancamento(String fitid, LocalDate data, BigDecimal valor, String descricao) {}
    record Extrato(String banco, String conta, LocalDate inicio, LocalDate fim, List<Lancamento> lancamentos) {}

    private OfxParser() {}

    static Extrato ler(byte[] bytes) {
        if (bytes == null || bytes.length == 0) throw new NegocioException("O arquivo está vazio");
        if (bytes.length > MAX_BYTES) throw new NegocioException("O arquivo OFX pode ter no máximo 5 MB");
        String texto = new String(bytes, charset(bytes));
        if (!texto.toUpperCase().contains("<OFX>")) throw new NegocioException("Isto não parece um extrato OFX");
        List<Lancamento> itens = new ArrayList<>();
        Matcher m = BLOCO.matcher(texto);
        while (m.find()) {
            String b = m.group(1);
            String fit = campo(b, "FITID");
            String dt = campo(b, "DTPOSTED");
            String valor = campo(b, "TRNAMT");
            if (fit == null || dt == null || valor == null) throw new NegocioException("Lançamento sem identificador, data ou valor no OFX");
            String desc = campo(b, "MEMO");
            if (desc == null || desc.isBlank()) desc = campo(b, "NAME");
            itens.add(new Lancamento(limitar(fit, 80), data(dt), dinheiro(valor), desc == null ? null : limitar(desc.trim(), 255)));
            if (itens.size() > MAX_LANCAMENTOS) throw new NegocioException("O extrato tem mais de " + MAX_LANCAMENTOS + " lançamentos");
        }
        if (itens.isEmpty()) throw new NegocioException("Nenhum lançamento encontrado no extrato");
        String ini = campo(texto, "DTSTART"), fim = campo(texto, "DTEND");
        String banco = campo(texto, "BANKID"), conta = campo(texto, "ACCTID");
        return new Extrato(banco == null ? null : limitar(banco, 30), conta == null ? "" : limitar(conta, 40), ini == null ? null : data(ini), fim == null ? null : data(fim), itens);
    }

    private static Charset charset(byte[] b) {
        String cab = new String(b, 0, Math.min(b.length, 400), StandardCharsets.ISO_8859_1).toUpperCase();
        if (cab.contains("CHARSET:1252") || cab.contains("CHARSET:\"1252\"") || cab.contains("ENCODING:USASCII")) return Charset.forName("windows-1252");
        return StandardCharsets.UTF_8;
    }

    private static String campo(String texto, String tag) {
        Matcher m = Pattern.compile("<" + tag + ">\\s*([^<\\r\\n]*)", Pattern.CASE_INSENSITIVE).matcher(texto);
        return m.find() ? m.group(1).trim() : null;
    }

    private static LocalDate data(String s) {
        try { return LocalDate.parse(s.trim().substring(0, 8), DIA); }
        catch (Exception e) { throw new NegocioException("Data inválida no OFX: " + limitar(s, 20)); }
    }

    private static BigDecimal dinheiro(String s) {
        try {
            String t = s.trim().replace(" ", "");
            if (t.contains(",") && !t.contains(".")) t = t.replace(',', '.');
            else if (t.contains(",") && t.contains(".")) t = t.replace(".", "").replace(',', '.');
            return new BigDecimal(t).setScale(2, java.math.RoundingMode.HALF_UP);
        } catch (Exception e) { throw new NegocioException("Valor inválido no OFX: " + limitar(s, 20)); }
    }

    private static String limitar(String s, int max) { return s.length() > max ? s.substring(0, max) : s; }
}

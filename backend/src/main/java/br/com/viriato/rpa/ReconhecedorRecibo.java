package br.com.viriato.rpa;

import br.com.viriato.fiscal.ObrigacaoModelo;
import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Regras de leitura do texto de um recibo: qual obrigação é e de que competência. Sem acesso a banco, para ser testável. */
final class ReconhecedorRecibo {
    private record Padrao(String nomeContem, String regex) {}

    /** Palavras-chave de recibos conhecidos, escolhidas pelo nome do modelo de obrigação. A primeira que combina com o nome vale. */
    private static final List<Padrao> PADROES = List.of(
            new Padrao("pgdas", "PGDAS|Gerador do Documento de Arrecada"),
            new Padrao("dctfweb", "DCTF\\s*Web"),
            new Padrao("dctf web", "DCTF\\s*Web"),
            new Padrao("reinf", "Reinf"),
            new Padrao("contribui", "EFD[\\s-]*Contribui|SPED\\s+Contribui"),
            new Padrao("icms", "EFD[\\s-]*ICMS|SPED\\s+Fiscal"),
            new Padrao("sped fiscal", "EFD[\\s-]*ICMS|SPED\\s+Fiscal"),
            new Padrao("contabil digital", "Escritura..o\\s+Cont.bil\\s+Digital|\\bECD\\b"),
            new Padrao("ecd", "Escritura..o\\s+Cont.bil\\s+Digital|\\bECD\\b"),
            new Padrao("contabil fiscal", "Escritura..o\\s+Cont.bil\\s+Fiscal|\\bECF\\b"),
            new Padrao("ecf", "Escritura..o\\s+Cont.bil\\s+Fiscal|\\bECF\\b"),
            new Padrao("fgts", "FGTS"));

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL;
    private static final String MES = "(0[1-9]|1[0-2])", ANO = "((?:19|20)\\d{2})";
    /** Mês/ano que não faz parte de uma data completa (dd/mm/aaaa) nem de outro número. */
    private static final Pattern MES_ANO = Pattern.compile("(?<![\\d/])" + MES + "/" + ANO + "(?!\\d)");
    private static final Pattern ROTULADO = Pattern.compile("(?:compet[eê]ncia|per[ií]odo\\s+de\\s+apura[cç][aã]o|per[ií]odo\\s+de\\s+refer[eê]ncia|m[eê]s\\s+de\\s+refer[eê]ncia|per[ií]odo)[^\\d]{0,40}" + MES + "\\s*/\\s*" + ANO, FLAGS);

    private ReconhecedorRecibo() {}

    static String semAcento(String s) { return Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(); }

    /** Expressão que identifica o recibo deste modelo: a configurada nele ou, na falta, a das palavras-chave pelo nome (mais o próprio nome). */
    static Pattern padraoDe(ObrigacaoModelo m) {
        try {
            if (m.getPadraoRecibo() != null && !m.getPadraoRecibo().isBlank()) return Pattern.compile(m.getPadraoRecibo(), FLAGS);
        } catch (PatternSyntaxException e) {
            // padrão salvo inválido: cai nas palavras-chave
        }
        String nome = semAcento(m.getNome());
        StringBuilder sb = new StringBuilder(Pattern.quote(m.getNome() == null ? "" : m.getNome().trim()));
        for (Padrao p : PADROES) {
            if (nome.contains(p.nomeContem())) { sb.append('|').append(p.regex()); break; }
        }
        return Pattern.compile(sb.toString(), FLAGS);
    }

    static boolean reconhece(ObrigacaoModelo m, String texto) {
        if (m.getNome() == null || m.getNome().isBlank()) return false;
        return padraoDe(m).matcher(texto).find();
    }

    /** Competências citadas, "MM/AAAA". As que vêm depois de um rótulo (Competência, Período de apuração...) têm preferência; sem rótulo, todas. */
    static Set<String> competencias(String texto) {
        Set<String> rotuladas = new LinkedHashSet<>();
        Matcher r = ROTULADO.matcher(texto);
        while (r.find()) rotuladas.add(r.group(1) + "/" + r.group(2));
        if (!rotuladas.isEmpty()) return rotuladas;
        Set<String> todas = new LinkedHashSet<>();
        Matcher m = MES_ANO.matcher(texto);
        while (m.find()) todas.add(m.group(1) + "/" + m.group(2));
        return todas;
    }
}

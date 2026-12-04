package br.com.viriato.matriz;

import br.com.viriato.cadastro.Cliente;
import br.com.viriato.cadastro.ClienteRepository;
import br.com.viriato.comum.Datas;
import br.com.viriato.comum.NegocioException;
import br.com.viriato.crm.Enums.RegimeTributario;
import br.com.viriato.fiscal.ClienteObrigacao;
import br.com.viriato.fiscal.ClienteObrigacaoRepository;
import br.com.viriato.fiscal.GeradorObrigacoesService;
import br.com.viriato.fiscal.ObrigacaoModelo;
import br.com.viriato.matriz.EnumsMatriz.*;
import br.com.viriato.seguranca.UsuarioLogado;
import br.com.viriato.usuario.Usuario;
import br.com.viriato.usuario.UsuarioRepository;
import br.com.viriato.auditoria.AuditoriaService;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.poi.ss.usermodel.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Importa a planilha antiga do escritório (uma aba por declaração). Reconhece as abas pelo nome e as colunas pelo cabeçalho, concilia as empresas
 * pelo CNPJ (ou código + nome), cria os grupos econômicos que faltam e traz situação, datas de transmissão, números de recibo e observações.
 * É idempotente (rodar de novo não duplica nada, e o que a pessoa já lançou à mão não é sobrescrito) e permite ver antes o que seria feito (simulação).
 */
@Service
public class PlanilhaImportador {
    static {
        // planilhas com muitos comentários (um arquivo interno por aba/comentário) passam do limite padrão de 1000; as demais proteções contra zip bomb continuam valendo
        org.apache.poi.openxml4j.util.ZipSecureFile.setMaxFileCount(20_000);
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(PlanilhaImportador.class);

    public record ResumoAba(String aba, String obrigacao, boolean reconhecida, int linhas, int conciliadas, int celulas, List<String> avisos) {}
    public record Resultado(boolean simulacao, int ano, int anoBase, List<ResumoAba> abas, int empresasConciliadas, List<String> naoConciliadas, int empresasCriadas, int gruposNovos,
                            int vinculosNovos, int processosNovos, int checkpoints, int notasNovas, List<String> avisos) {}

    /** Como cada aba é lida: palavra do nome da obrigação, abas mensais (colunas = meses) ou anuais (colunas = checkpoints), e o que cada coluna significa. */
    private record Tipo(String chave, String palavraModelo, boolean mensal, boolean soCadastro) {}

    private static final List<Tipo> TIPOS = List.of(
            new Tipo("dctfweb", "dctf", true, false), new Tipo("reinf", "reinf", true, false),
            new Tipo("ecd", "ecd", false, false), new Tipo("ecf", "ecf", false, false), new Tipo("defis", "defis", false, false),
            new Tipo("dimob", "dimob", false, false), new Tipo("dmed", "dmed", false, false), new Tipo("ibge", "ibge", false, false),
            new Tipo("informe", "informe", false, false), new Tipo("distribuicao 20", "distribuicao", false, false),
            new Tipo("distribuicao", null, false, true), new Tipo("lucro", null, false, true));

    private static final Pattern DATA_TEXTO = Pattern.compile("(\\d{1,2})[/.\\-](\\d{1,2})[/.\\-](\\d{2,4})");
    private static final String[] MESES_PT = {"jan", "fev", "mar", "abr", "mai", "jun", "jul", "ago", "set", "out", "nov", "dez"};
    private static final String[] MESES_COMPLETOS = {"janeiro", "fevereiro", "marco", "abril", "maio", "junho", "julho", "agosto", "setembro", "outubro", "novembro", "dezembro"};

    private final ContabilEscopo escopo;
    private final ClienteRepository clientes;
    private final UsuarioRepository usuarios;
    private final ClienteObrigacaoRepository vinculos;
    private final ProcessoCheckpointRepository checkpoints;
    private final ProcessoNotaCelulaRepository notas;
    private final GrupoEconomicoRepository grupos;
    private final HistoricoRegimeRepository historico;
    private final CadastroMatrizService cadastro;
    private final GeradorObrigacoesService gerador;
    private final br.com.viriato.processo.ProcessoRepository processos;
    private final AuditoriaService auditoria;
    private final PlatformTransactionManager tm;

    public PlanilhaImportador(ContabilEscopo escopo, ClienteRepository clientes, UsuarioRepository usuarios, ClienteObrigacaoRepository vinculos, ProcessoCheckpointRepository checkpoints,
                              ProcessoNotaCelulaRepository notas, GrupoEconomicoRepository grupos, HistoricoRegimeRepository historico, CadastroMatrizService cadastro,
                              GeradorObrigacoesService gerador, br.com.viriato.processo.ProcessoRepository processos, AuditoriaService auditoria, PlatformTransactionManager tm) {
        this.escopo = escopo;
        this.clientes = clientes;
        this.usuarios = usuarios;
        this.vinculos = vinculos;
        this.checkpoints = checkpoints;
        this.notas = notas;
        this.grupos = grupos;
        this.historico = historico;
        this.cadastro = cadastro;
        this.gerador = gerador;
        this.processos = processos;
        this.auditoria = auditoria;
        this.tm = tm;
    }

    // ---------- leitura da planilha ----------

    private static final class Linha {
        final Map<String, Object> campos = new HashMap<>();   // cabeçalho normalizado -> valor
        Object[] brutos = new Object[0];   // a linha inteira por posição da coluna, para as abas mensais
        int numero;
        Object c(String... chaves) {
            for (String k : chaves) for (var e : campos.entrySet()) if (e.getKey().equals(k) || e.getKey().startsWith(k)) { if (texto(e.getValue()) != null || e.getValue() instanceof java.time.LocalDateTime) return e.getValue(); }
            return null;
        }
        String t(String... chaves) { return texto(c(chaves)); }
    }

    private enum KindMes { UNICA, TRANSMITIDA, SITUACAO, OBS, PROCESSADA }

    /** Coluna de uma aba mensal: a que competência pertence ({@code ano} 0 = não vem escrito no título) e o que ela guarda. */
    private record ColunaMes(int col, int ano, int mes, KindMes kind) {}

    private record Aba(String nome, List<Linha> linhas, boolean temCabecalho, List<ColunaMes> colunasMes) {}

    private static final int MAX_COLUNAS = 100;
    private static final Pattern TITULO_MES = Pattern.compile("^(transmitida|transmissao|situacao fiscal|observacao|obs|processada|processamento)?\\s*(\\d{1,2})\\s*/\\s*(\\d{4})$");

    static String texto(Object o) {
        if (o == null) return null;
        String s;
        if (o instanceof Double d) s = d == Math.floor(d) && !d.isInfinite() ? String.valueOf(d.longValue()) : String.valueOf(d);
        else s = o.toString();
        s = s.replace(' ', ' ').trim();
        return s.isEmpty() ? null : s;
    }

    static String norm(String t) { return ContabilEscopo.normalizar(t).replaceAll("\\s+", " "); }

    private Object valor(Cell c, DataFormatter fmt) {
        if (c == null) return null;
        CellType t = c.getCellType() == CellType.FORMULA ? c.getCachedFormulaResultType() : c.getCellType();
        return switch (t) {
            case NUMERIC -> DateUtil.isCellDateFormatted(c) ? c.getLocalDateTimeCellValue() : (Object) c.getNumericCellValue();
            case STRING -> c.getStringCellValue();
            case BOOLEAN -> c.getBooleanCellValue() ? "SIM" : "NÃO";
            default -> null;
        };
    }

    private List<Aba> ler(InputStream in) throws IOException {
        List<Aba> out = new ArrayList<>();
        DataFormatter fmt = new DataFormatter();
        try (Workbook wb = WorkbookFactory.create(in)) {
            for (int s = 0; s < wb.getNumberOfSheets(); s++) {
                Sheet ws = wb.getSheetAt(s);
                int ultima = Math.min(ws.getLastRowNum(), 5000);
                int cab = -1;
                for (int r = ws.getFirstRowNum(); r <= Math.min(ultima, ws.getFirstRowNum() + 10); r++) {
                    Row row = ws.getRow(r);
                    if (row == null) continue;
                    Set<String> ts = new HashSet<>();
                    for (int c = 0; c < Math.min(row.getLastCellNum(), MAX_COLUNAS); c++) { String v = texto(valor(row.getCell(c), fmt)); if (v != null) ts.add(norm(v)); }
                    boolean cod = ts.stream().anyMatch(x -> x.equals("cod") || x.equals("codigo") || x.equals("cod."));
                    boolean cli = ts.stream().anyMatch(x -> x.startsWith("cliente"));
                    if (cod && cli) { cab = r; break; }
                }
                if (cab < 0) { out.add(new Aba(ws.getSheetName(), List.of(), false, List.of())); continue; }
                Row hr = ws.getRow(cab);
                int colunas = Math.min(hr.getLastCellNum(), MAX_COLUNAS);
                String[] rotulos = new String[colunas];
                Object[] bruto = new Object[colunas];
                for (int c = 0; c < colunas; c++) { bruto[c] = valor(hr.getCell(c), fmt); String v = texto(bruto[c]); rotulos[c] = v == null ? "" : norm(v); }
                int inicio = cab + 1;
                Row sub = ws.getRow(cab + 1);
                if (sub != null) {   // segunda linha de cabeçalho (ex.: meses logo abaixo de um título)
                    int preenchidas = 0; boolean temCod = false;
                    for (int c = 0; c < Math.min(sub.getLastCellNum(), colunas); c++) {
                        Object v = valor(sub.getCell(c), fmt);
                        if (texto(v) != null || v instanceof java.time.LocalDateTime) preenchidas++;
                        if (c < 3 && texto(v) != null) temCod = true;
                    }
                    if (!temCod && preenchidas >= 3) {
                        for (int c = 0; c < colunas; c++) { Object v = valor(sub.getCell(c), fmt); if (texto(v) != null || v instanceof java.time.LocalDateTime) { bruto[c] = v; if (rotulos[c].isEmpty() || mesDe(v) != null) rotulos[c] = texto(v) == null ? "" : norm(texto(v)); } }
                        inicio = cab + 2;
                    }
                }
                List<ColunaMes> colunasMes = new ArrayList<>();
                int anoAtual = 0, mesAtual = 0;
                for (int c = 0; c < colunas; c++) {
                    if (bruto[c] instanceof java.time.LocalDateTime d) { colunasMes.add(new ColunaMes(c, d.getYear(), d.getMonthValue(), KindMes.UNICA)); continue; }
                    Matcher tm = TITULO_MES.matcher(rotulos[c]);
                    if (tm.find()) {
                        int mes = Integer.parseInt(tm.group(2)), anoT = Integer.parseInt(tm.group(3));
                        if (mes < 1 || mes > 12) continue;
                        String pre = tm.group(1);
                        KindMes k = pre == null ? KindMes.UNICA : pre.startsWith("transmi") ? KindMes.TRANSMITIDA : pre.startsWith("situacao") ? KindMes.SITUACAO : pre.startsWith("proces") ? KindMes.PROCESSADA : KindMes.OBS;
                        anoAtual = anoT; mesAtual = mes;
                        colunasMes.add(new ColunaMes(c, anoT, mes, k));
                    } else if (rotulos[c].equals("processada") && mesAtual > 0) colunasMes.add(new ColunaMes(c, anoAtual, mesAtual, KindMes.PROCESSADA));
                    else { Integer mes = mesDe(bruto[c]); if (mes != null) colunasMes.add(new ColunaMes(c, 0, mes, KindMes.UNICA)); }
                }
                List<Linha> linhas = new ArrayList<>();
                for (int r = inicio; r <= ultima; r++) {
                    Row row = ws.getRow(r);
                    if (row == null) continue;
                    Linha l = new Linha();
                    l.numero = r + 1;
                    boolean algum = false;
                    for (int c = 0; c < colunas; c++) {
                        if (rotulos[c].isEmpty()) continue;
                        Object v = valor(row.getCell(c), fmt);
                        if (v == null) continue;
                        l.campos.putIfAbsent(rotulos[c], v);
                    }
                    l.brutos = new Object[colunas];
                    for (int c = 0; c < colunas; c++) l.brutos[c] = valor(row.getCell(c), fmt);
                    algum = l.t("cod", "codigo", "cod.") != null || l.t("clientes", "cliente") != null;
                    if (algum) linhas.add(l);
                }
                out.add(new Aba(ws.getSheetName(), linhas, true, colunasMes));
            }
        }
        return out;
    }

    /** Mês (1..12) que o título de uma coluna representa: data, "03/2026", "03" ou nome do mês abreviado. */
    static Integer mesDe(Object o) {
        if (o == null) return null;
        if (o instanceof java.time.LocalDateTime d) return d.getMonthValue();
        String t = texto(o);
        if (t == null) return null;
        String n = norm(t);
        Matcher m = Pattern.compile("^(\\d{1,2})\\s*[/.\\-]\\s*(\\d{2,4})$").matcher(n);
        if (m.find()) { int v = Integer.parseInt(m.group(1)); return v >= 1 && v <= 12 ? v : null; }
        if (n.matches("^\\d{1,2}$")) { int v = Integer.parseInt(n); return v >= 1 && v <= 12 ? v : null; }
        Matcher nome = Pattern.compile("^([a-z]+)\\.?(?:\\s*[/\\-]\\s*\\d{2,4})?$").matcher(n);
        if (nome.find()) {
            String w = nome.group(1);
            for (int i = 0; i < 12; i++) if (w.equals(MESES_PT[i]) || w.equals(MESES_COMPLETOS[i])) return i + 1;
        }
        return null;
    }

    static LocalDate data(Object o) {
        if (o == null) return null;
        if (o instanceof java.time.LocalDateTime d) return d.toLocalDate();
        String t = texto(o);
        if (t == null) return null;
        Matcher m = DATA_TEXTO.matcher(t);
        if (m.find()) {
            try {
                int a = Integer.parseInt(m.group(3));
                return LocalDate.of(a < 100 ? 2000 + a : a, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
            } catch (RuntimeException e) { return null; }
        }
        return null;
    }

    /** Pendência fiscal, cobrança ao cliente ou apenas histórico, pelo que o texto da observação diz. */
    static String tipoNota(String t) {
        String n = norm(t);
        if (n.contains("pendencia") || n.contains("malha") || n.contains("divida ativa") || n.contains("exigibilidade")) return "PENDENCIA_FISCAL";
        if (n.contains("aguardando") || n.contains("cobrar") || n.contains("nao enviou") || n.contains("nao envia") || n.contains("falta") || n.contains("sem dados") || n.contains("extrato")) return "COBRANCA_CLIENTE";
        return "HISTORICO";
    }

    static boolean positivo(String t) {
        if (t == null) return false;
        String n = norm(t);
        return n.equals("ok") || n.startsWith("ok ") || n.equals("sim") || n.startsWith("sim ") || n.equals("x") || n.contains("transmitid") || n.contains("entregue") || n.contains("gerado") || n.equals("s")
                || n.startsWith("fechad") || n.contains("concluid") || n.contains("finalizad");
    }

    static StatusAplicabilidade aplicabilidadeDe(String t) {
        if (t == null) return null;
        String n = norm(t);
        if (n.contains("baixad")) return StatusAplicabilidade.BAIXADA;
        if (n.contains("arquivo morto")) return StatusAplicabilidade.ARQUIVO_MORTO;
        if (n.contains("paralisad")) return StatusAplicabilidade.PARALISADA;
        if (n.contains("sem movimento")) return StatusAplicabilidade.SEM_MOVIMENTO;
        if (n.contains("nao obrigad") || n.contains("dispensad")) return StatusAplicabilidade.NAO_OBRIGADA;
        if (n.contains("inativ")) return StatusAplicabilidade.INATIVA;
        return null;
    }

    static RegimeHistorico regimeDe(String t) {
        if (t == null) return null;
        String n = norm(t);
        if (n.contains("-") || n.contains("/")) return null;   // "LP - LR": mudou de regime, não dá para escolher
        if (n.equals("sn") || n.startsWith("simples") || n.equals("mei")) return RegimeHistorico.SN;
        if (n.equals("lp") || n.startsWith("presumido")) return RegimeHistorico.LP;
        if (n.equals("lr") || n.startsWith("real")) return RegimeHistorico.LR;
        if (n.startsWith("imune")) return RegimeHistorico.IMUNE;
        if (n.startsWith("isent")) return RegimeHistorico.ISENTA;
        return null;
    }

    static RegimeTributario regimeCliente(RegimeHistorico r) {
        return switch (r) { case SN -> RegimeTributario.SIMPLES_NACIONAL; case LP -> RegimeTributario.LUCRO_PRESUMIDO; case LR -> RegimeTributario.LUCRO_REAL; case IMUNE, ISENTA -> RegimeTributario.IMUNE_ISENTA; };
    }

    // ---------- importação ----------

    private static final class Contagem {
        int conciliadas, gruposNovos, vinculosNovos, processosNovos, checkpoints, notas, empresasCriadas;
        final Set<Long> empresas = new HashSet<>();
        final Set<String> naoConciliadas = new LinkedHashSet<>();
        final Set<String> gruposVistos = new HashSet<>();
        final Set<Long> cadastroFeito = new HashSet<>();
        final List<String> avisos = new ArrayList<>();
        final Map<String, Integer> colaboradoresAusentes = new TreeMap<>();
        int historicoIgnorado;
    }

    public Resultado importar(UsuarioLogado quem, InputStream xlsx, int ano, int anoBase, boolean confirmar, boolean criarEmpresas) {
        escopo.exigirAcesso(quem);
        if (ano < 2000 || ano > 2100 || anoBase < 2000 || anoBase > 2100) throw new NegocioException("Ano inválido");
        Long tid = quem.tenantId();
        List<Aba> abas;
        try { abas = ler(xlsx); } catch (IOException | RuntimeException e) { log.warn("Falha ao ler a planilha de declarações", e); throw new NegocioException("Não foi possível ler a planilha: envie um arquivo .xlsx válido"); }
        if (abas.stream().noneMatch(Aba::temCabecalho)) throw new NegocioException("Nenhuma aba com o cabeçalho esperado (COD e CLIENTES) foi encontrada");
        Contagem tot = new Contagem();
        List<ObrigacaoModelo> modelos = escopo.modelos(tid);
        Indice ind = new Indice(tid);
        TransactionTemplate tx = new TransactionTemplate(tm);
        List<ResumoAba> resumos = new ArrayList<>();
        for (Aba aba : abas) {
            Tipo tipo = tipoDe(aba.nome());
            List<String> avisos = new ArrayList<>();
            if (!aba.temCabecalho()) { resumos.add(new ResumoAba(aba.nome(), null, false, 0, 0, 0, List.of("Aba ignorada: sem o cabeçalho COD/CLIENTES"))); continue; }
            if (tipo == null) { resumos.add(new ResumoAba(aba.nome(), null, false, aba.linhas().size(), 0, 0, List.of("Aba não reconhecida: ignorada"))); continue; }
            ObrigacaoModelo modelo = tipo.palavraModelo() == null ? null : modelos.stream().filter(m -> norm(m.getNome()).contains(tipo.palavraModelo())).findFirst().orElse(null);
            if (tipo.palavraModelo() != null && modelo == null) avisos.add("Não há obrigação \"" + tipo.palavraModelo().toUpperCase() + "\" cadastrada no setor Contábil: só os dados cadastrais (grupo, regime, código) desta aba serão importados");
            int conciliadas = 0, celulas = 0;
            for (Linha l : aba.linhas()) {
                if (l.t("clientes", "cliente") == null && l.t("cnpj") == null) continue;
                String[] motivo = {"empresa não encontrada"};
                Cliente c = ind.conciliar(l, tot, confirmar && criarEmpresas, criarEmpresas, tid, motivo);
                if (c == null) { tot.naoConciliadas.add(rotuloLinha(l) + " (" + motivo[0] + ")"); continue; }
                conciliadas++;
                if (c.getId() == null) continue;   // simulação: empresa que seria criada, sem dados para ler ainda
                if (tot.empresas.add(c.getId())) tot.conciliadas++;
                final Cliente cliente = c;
                final ObrigacaoModelo mod = modelo;
                final int[] n = {0};
                try {
                    if (confirmar) tx.executeWithoutResult(s -> n[0] = linha(tid, quem, ind, cliente, l, aba, tipo, mod, ano, anoBase, tot, true, avisos));
                    else n[0] = linha(tid, quem, ind, cliente, l, aba, tipo, mod, ano, anoBase, tot, false, avisos);
                } catch (RuntimeException e) {
                    avisos.add("Linha " + l.numero + " (" + rotuloLinha(l) + "): " + (e instanceof NegocioException ? e.getMessage() : "não foi possível gravar"));
                }
                celulas += n[0];
            }
            resumos.add(new ResumoAba(aba.nome(), modelo == null ? (tipo.soCadastro() || tipo.palavraModelo() == null ? "só dados cadastrais" : null) : modelo.getNome(), true, aba.linhas().size(), conciliadas, celulas,
                    limitar(avisos)));
        }
        tot.colaboradoresAusentes.forEach((n, q) -> tot.avisos.add("Colaborador \"" + n + "\" não foi encontrado entre os funcionários (" + q + " linhas): o responsável dessas obrigações ficou em branco"));
        if (tot.historicoIgnorado > 0) tot.avisos.add(tot.historicoIgnorado + " observações só informativas (sem data, OK, pendência ou cobrança) de competências sem processo não foram importadas, para não abrir processos atrasados que não existem; elas entram no histórico se o processo já existir");
        if (confirmar) auditoria.registrar(tid, quem.id(), "IMPORTACAO_PLANILHA", "Planilha de declarações " + ano + ": " + tot.conciliadas + " empresas, " + tot.processosNovos + " processos novos, "
                + tot.checkpoints + " checkpoints, " + tot.notas + " notas");
        return new Resultado(!confirmar, ano, anoBase, resumos, tot.conciliadas, tot.naoConciliadas.stream().limit(200).toList(), tot.empresasCriadas, tot.gruposNovos, tot.vinculosNovos, tot.processosNovos, tot.checkpoints, tot.notas, tot.avisos);
    }

    private static List<String> limitar(List<String> avisos) {
        if (avisos.size() <= 25) return avisos;
        List<String> r = new ArrayList<>(avisos.subList(0, 25));
        r.add("… e mais " + (avisos.size() - 25) + " avisos");
        return r;
    }

    static Tipo tipoDe(String nomeAba) {
        String n = norm(nomeAba);
        if (n.startsWith("planilha") || n.startsWith("plan")) return null;
        for (Tipo t : TIPOS) if (n.contains(t.chave())) return t;
        return null;
    }

    private static String rotuloLinha(Linha l) {
        String cod = l.t("cod", "codigo", "cod."), nome = l.t("clientes", "cliente");
        return (cod == null ? "" : cod + " - ") + (nome == null ? "sem nome" : nome);
    }

    /** Uma empresa × uma aba: dados cadastrais, vínculo, responsável, aplicabilidade e as células (checkpoints e notas). Devolve quantas células tiveram dados. */
    private int linha(Long tid, UsuarioLogado quem, Indice ind, Cliente c, Linha l, Aba aba, Tipo tipo, ObrigacaoModelo modelo, int ano, int anoBase, Contagem tot, boolean gravar, List<String> avisos) {
        dadosCadastrais(tid, c, l, anoBase, tot, gravar);
        if (modelo == null) return 0;
        ClienteObrigacao v = vinculos.findByClienteIdAndModeloIdAndTenantId(c.getId(), modelo.getId(), tid).orElse(null);
        if (v == null) {
            tot.vinculosNovos++;
            if (!gravar) v = new ClienteObrigacao(); else { v = new ClienteObrigacao(); v.setTenantId(tid); v.setClienteId(c.getId()); v.setModeloId(modelo.getId()); v.setPersonalizado(true); v = vinculos.save(v); }
        }
        String colab = l.t("colaborador");
        StatusAplicabilidade nova = aplicabilidadeDe(colab);   // "INATIVA" no lugar do colaborador
        for (String k : new String[]{"situacao", "observacoes", "observacao", "obs"}) {
            StatusAplicabilidade a = aplicabilidadeDe(l.t(k));
            if (a != null && (nova == null || nova == StatusAplicabilidade.INATIVA)) nova = a;
        }
        if (v.getStatusAplicabilidade() != StatusAplicabilidade.ATIVA) return 0;   // já dispensada: nada de processo nem checkpoint
        if (colab != null && aplicabilidadeDe(colab) == null && v.getResponsavelId() == null) {
            Long u = ind.responsavel(colab);
            if (u != null && gravar) { v.setResponsavelId(u); v.setPersonalizado(true); }
            else if (u == null) tot.colaboradoresAusentes.merge(colab.trim(), 1, Integer::sum);
        }
        if (nova != null) { if (gravar) { v.setStatusAplicabilidade(nova); v.setPersonalizado(true); vinculos.save(v); } return 0; }
        if (gravar) vinculos.save(v);
        int celulas = 0;
        List<Integer> meses = MatrizOperacionalService.meses(modelo);
        if (tipo.mensal()) {
            Map<Integer, Map<KindMes, Object>> porCompetencia = new TreeMap<>();
            for (ColunaMes cm : aba.colunasMes()) {
                if (cm.col() >= l.brutos.length) continue;
                Object bruto = l.brutos[cm.col()];
                if (texto(bruto) == null && !(bruto instanceof java.time.LocalDateTime)) continue;
                int a = cm.ano() == 0 ? ano : cm.ano();
                porCompetencia.computeIfAbsent(a * 100 + cm.mes(), k -> new EnumMap<>(KindMes.class)).putIfAbsent(cm.kind(), bruto);
            }
            String obsGeral = l.t("observacao", "observacoes");
            for (var e : porCompetencia.entrySet()) {
                int a = e.getKey() / 100, mes = e.getKey() % 100;
                if (!meses.contains(mes)) continue;
                Dados d = dadosMes(e.getValue());
                if (d.vazio()) continue;
                celulas += gravarCelula(tid, quem, c, v, modelo, a, mes, d, tot, gravar, avisos);
            }
            if (celulas == 0 && obsGeral != null && !meses.isEmpty()) {
                Dados d = new Dados();
                d.notas.add(new String[]{"HISTORICO", "Planilha: " + obsGeral});
                celulas += gravarCelula(tid, quem, c, v, modelo, ano, meses.get(meses.size() - 1), d, tot, gravar, avisos);
            }
        } else if (!meses.isEmpty()) {
            Dados d = dadosAnuais(l, tipo);
            if (!d.vazio()) celulas += gravarCelula(tid, quem, c, v, modelo, anoBase, meses.get(meses.size() - 1), d, tot, gravar, avisos);
        }
        return celulas;
    }

    private static final class Dados {
        LocalDate transmissao, conferenciaData;
        EtapaArquivo etapa;
        String recibo, situacaoFiscal;
        TipoCertificado certificado;
        StatusProcessamento status;
        boolean conferido;
        final List<String[]> notas = new ArrayList<>();
        /** Só texto informativo (sem data, OK, pendência ou cobrança): não vale abrir um processo só para guardá-lo. */
        boolean somenteHistorico() { return transmissao == null && etapa == null && recibo == null && certificado == null && status == null && !conferido && situacaoFiscal == null && notas.stream().allMatch(n -> n[0].equals("HISTORICO")); }
        boolean vazio() { return transmissao == null && etapa == null && recibo == null && certificado == null && status == null && !conferido && situacaoFiscal == null && notas.isEmpty(); }
    }

    /** Uma competência de aba mensal: a coluna "transmitida" (data, OK, andamento...), a situação fiscal, a observação e o "processada" avulso, ou o valor único do mês. */
    private Dados dadosMes(Map<KindMes, Object> v) {
        Dados d = new Dados();
        Object transm = v.getOrDefault(KindMes.TRANSMITIDA, v.get(KindMes.UNICA));
        LocalDate dt = data(transm);
        String t = texto(transm);
        if (dt != null) d.transmissao = dt;
        else if (t != null) {
            String n = norm(t);
            if (n.contains("retificar")) { d.etapa = EtapaArquivo.RETIFICAR; d.notas.add(new String[]{"OBSERVACAO", "Planilha: " + t}); }
            else if (n.contains("malha")) d.status = StatusProcessamento.EM_MALHA;
            else if (n.contains("pendencia")) { d.status = StatusProcessamento.COM_PENDENCIA; d.notas.add(new String[]{"PENDENCIA_FISCAL", "Planilha: " + t}); }
            else if (n.contains("andamento") || n.contains("aguard")) d.status = StatusProcessamento.AGUARDANDO;
            else if (positivo(t)) d.status = StatusProcessamento.PROCESSADA;
            else if (!n.equals("-")) d.notas.add(new String[]{tipoNota(t), "Planilha: " + t});
        }
        if (v.get(KindMes.PROCESSADA) != null && d.status == null) d.status = StatusProcessamento.PROCESSADA;
        String fiscal = texto(v.get(KindMes.SITUACAO));
        if (fiscal != null) {
            d.situacaoFiscal = fiscal.length() > 500 ? fiscal.substring(0, 500) : fiscal;
            if (!situacaoLimpa(fiscal)) {
                if (d.status == null || d.status == StatusProcessamento.PROCESSADA) d.status = StatusProcessamento.COM_PENDENCIA;
                d.notas.add(new String[]{"PENDENCIA_FISCAL", "Planilha (situação fiscal): " + fiscal});
            }
        }
        String obs = texto(v.get(KindMes.OBS));
        if (obs != null && !positivo(obs)) d.notas.add(new String[]{tipoNota(obs), "Planilha: " + obs});
        return d;
    }

    /** "Sem pendência", "não foram detectadas pendências", "ok"... Qualquer outro texto (dívida ativa, parcelamento, inscrição...) conta como pendência fiscal. */
    static boolean situacaoLimpa(String t) {
        String n = norm(t);
        if (n.contains("sem pendencia") || n.contains("nao foram detectadas") || n.contains("nao ha pendencia") || n.contains("nada consta") || n.contains("esta ok")) return true;
        return n.equals("ok") || n.startsWith("ok ") || n.equals("-");
    }

    private Dados dadosAnuais(Linha l, Tipo tipo) {
        Dados d = new Dados();
        Object transm = l.c("transmitida", "entregue", "trasmissao", "transmissao");
        LocalDate dt = data(transm);
        if (dt != null) d.transmissao = dt;
        else if (positivo(texto(transm))) d.status = StatusProcessamento.PROCESSADA;
        String arq = l.t("arquivo gerado", "arq na pasta");
        if (positivo(arq)) d.etapa = EtapaArquivo.GERADO;
        String rec = l.t("confirmacao do rec", "confirmacao", "recibo");
        if (rec != null && !positivo(rec) && rec.length() >= 4) d.recibo = rec.length() > 200 ? rec.substring(0, 200) : rec;
        String cert = l.t("certificado");
        if (cert != null) {
            String n = norm(cert);
            if (n.contains("procur")) d.certificado = TipoCertificado.PROCURACAO;
            else if (n.startsWith("nao")) d.certificado = TipoCertificado.NAO_POSSUI;
            else if (positivo(cert) || n.contains("proprio")) d.certificado = TipoCertificado.PROPRIO;
        }
        if (positivo(l.t("conferencia"))) d.conferido = true;
        if (tipo.chave().equals("informe") && positivo(l.t("informe enviados"))) d.status = StatusProcessamento.PROCESSADA;
        for (String k : new String[]{"observacoes", "observacao", "obs", "situacao", "questionario"}) {
            String o = l.t(k);
            if (o != null && !positivo(o) && aplicabilidadeDe(o) == null && o.length() > 2) d.notas.add(new String[]{tipoNota(o), "Planilha: " + o});
        }
        return d;
    }

    private int gravarCelula(Long tid, UsuarioLogado quem, Cliente c, ClienteObrigacao v, ObrigacaoModelo m, int ano, int mes, Dados d, Contagem tot, boolean gravar, List<String> avisos) {
        var existente = processos.findFirstByTenantIdAndClienteIdAndObrigacaoModeloIdAndCompetenciaAnoAndCompetenciaMes(tid, c.getId(), m.getId(), ano, mes);
        if (existente.isEmpty() && d.somenteHistorico()) { tot.historicoIgnorado++; return 0; }
        if (existente.isEmpty()) tot.processosNovos++;
        if (!gravar) { tot.checkpoints++; tot.notas += d.notas.size(); return 1; }
        Long pid = existente.map(p -> p.getId()).orElseGet(() -> gerador.garantirProcesso(tid, c, v, m, ano, mes));
        ProcessoCheckpoint cp = checkpoints.findByProcessoIdAndTenantId(pid, tid).orElseGet(() -> { var n = new ProcessoCheckpoint(); n.setTenantId(tid); n.setProcessoId(pid); return n; });
        boolean mudou = false;
        if (cp.getDataTransmissao() == null && d.transmissao != null) { cp.setDataTransmissao(d.transmissao); mudou = true; }
        if (cp.getEtapaArquivo() == null && d.etapa != null) { cp.setEtapaArquivo(d.etapa); mudou = true; }
        if (cp.getNumeroRecibo() == null && d.recibo != null) { cp.setNumeroRecibo(d.recibo); mudou = true; }
        if (cp.getSituacaoFiscalResumo() == null && d.situacaoFiscal != null) { cp.setSituacaoFiscalResumo(d.situacaoFiscal); mudou = true; }
        if (cp.getTipoCertificadoUsado() == null && d.certificado != null) { cp.setTipoCertificadoUsado(d.certificado); mudou = true; }
        if (cp.getStatusProcessamento() == null && d.status != null) { cp.setStatusProcessamento(d.status); mudou = true; }
        if (cp.getConferidoPorId() == null && d.conferido) { cp.setConferidoPorId(quem.id()); cp.setDataConferencia(Datas.hoje()); mudou = true; }
        if (mudou || cp.getId() == null) { if (cp.getOrigem() == null) cp.setOrigem("PLANILHA"); checkpoints.save(cp); if (mudou) tot.checkpoints++; }
        for (String[] n : d.notas) {
            String texto = n[1].length() > 2000 ? n[1].substring(0, 2000) : n[1];
            TipoNota tipo = TipoNota.valueOf(n[0]);
            if (notas.existsByProcessoIdAndTipoAndConteudo(pid, tipo, texto)) continue;
            ProcessoNotaCelula nota = new ProcessoNotaCelula();
            nota.setTenantId(tid);
            nota.setProcessoId(pid);
            nota.setCampoReferencia("planilha");
            nota.setAutorId(quem.id());
            nota.setConteudo(texto);
            nota.setTipo(tipo);
            notas.save(nota);
            tot.notas++;
        }
        return 1;
    }

    private void dadosCadastrais(Long tid, Cliente c, Linha l, int ano, Contagem tot, boolean gravar) {
        if (!tot.cadastroFeito.add(c.getId())) return;
        boolean alterou = false;
        String grupo = l.t("grupos", "grupo");
        if (grupo != null && c.getGrupoEconomicoId() == null) {
            String nome = grupo.trim().replaceAll("\\s+", " ");
            var existente = grupos.findByTenantIdAndNomeIgnoreCase(tid, nome);
            if (existente.isEmpty() && tot.gruposVistos.add(norm(nome))) tot.gruposNovos++;
            if (gravar) { c.setGrupoEconomicoId(cadastro.acharOuCriar(tid, nome).getId()); alterou = true; }
        }
        String cod = l.t("cod", "codigo", "cod.");
        if (cod != null && c.getCodigoLegado() == null && cod.length() <= 30) { if (gravar) c.setCodigoLegado(cod); alterou = true; }
        RegimeHistorico reg = regimeDe(l.t("trib"));
        if (reg != null && gravar) {
            if (c.getRegimeTributario() == null) { c.setRegimeTributario(regimeCliente(reg)); alterou = true; }
            if (historico.findByClienteIdAndTenantIdOrderByDataInicioDesc(c.getId(), tid).isEmpty()) {
                var h = new HistoricoRegime();
                h.setTenantId(tid); h.setClienteId(c.getId()); h.setRegime(reg); h.setDataInicio(LocalDate.of(ano, 1, 1)); h.setObservacao("Importado da planilha de declarações");
                historico.save(h);
            }
        }
        if (alterou && gravar) clientes.save(c);
    }

    /** Empresas e funcionários do sistema em memória, para conciliar rápido (CNPJ, código, nome). */
    private final class Indice {
        final Map<String, Cliente> porCnpj = new HashMap<>(), porCodigo = new HashMap<>(), porNome = new HashMap<>();
        final Map<String, List<Usuario>> usuariosPorNome = new HashMap<>();

        Indice(Long tid) {
            for (Cliente c : clientes.findByTenantIdOrderByNome(tid)) registrar(c);
            for (Usuario u : usuarios.findByTenantIdOrderByNome(tid)) {
                if (!u.isAtivo()) continue;
                String n = norm(u.getNome());
                usuariosPorNome.computeIfAbsent(n, k -> new ArrayList<>()).add(u);
                usuariosPorNome.computeIfAbsent(n.split(" ")[0], k -> new ArrayList<>()).add(u);
            }
        }

        void registrar(Cliente c) {
            if (c.getCnpj() != null) porCnpj.putIfAbsent(c.getCnpj().replaceAll("\\D", ""), c);
            if (c.getCodigoLegado() != null) porCodigo.putIfAbsent(c.getCodigoLegado().trim(), c);
            if (c.getNumero() != null) porCodigo.putIfAbsent(c.getNumero().trim(), c);
            porNome.putIfAbsent(norm(c.getNome()), c);
        }

        Long responsavel(String colaborador) {
            List<Usuario> us = usuariosPorNome.get(norm(colaborador));
            return us != null && us.stream().map(Usuario::getId).distinct().count() == 1 ? us.get(0).getId() : null;
        }

        Cliente conciliar(Linha l, Contagem tot, boolean criar, boolean podeCriar, Long tid, String[] motivo) {
            String cnpj = l.t("cnpj") == null ? null : l.t("cnpj").replaceAll("\\D", "");
            if (cnpj != null && cnpj.length() >= 12 && cnpj.length() < 14) cnpj = "0".repeat(14 - cnpj.length()) + cnpj;   // o Excel perde os zeros à esquerda
            String cod = l.t("cod", "codigo", "cod."), nome = l.t("clientes", "cliente");
            Cliente c = null;
            if (cnpj != null && cnpj.length() == 14) c = porCnpj.get(cnpj);
            if (c == null && cod != null) {
                Cliente pc = porCodigo.get(cod);
                if (pc != null && (nome == null || nomesParecidos(pc.getNome(), nome))) c = pc;
            }
            if (c == null && nome != null) c = porNome.get(norm(nome));
            if (c == null && podeCriar) {
                if (nome == null || cod == null) { motivo[0] = "sem nome ou código para criar a empresa"; return null; }
                if (clientes.existsByTenantIdAndNumero(tid, cod)) { motivo[0] = "o número " + cod + " já pertence a outra empresa"; return null; }
                if (clientes.existsByTenantIdAndNomeIgnoreCase(tid, nome)) { motivo[0] = "já existe outra empresa com este nome"; return null; }
                Cliente n = new Cliente();
                n.setTenantId(tid); n.setNumero(cod); n.setNome(nome.trim()); n.setCodigoLegado(cod);
                if (cnpj != null && cnpj.length() == 14) n.setCnpj(cnpj);
                n.setStatusContratual(br.com.viriato.crm.Enums.StatusContratual.ATIVO);
                c = criar ? clientes.save(n) : n;   // simulação: empresa de mentira (sem id), só para não contar duas vezes
                registrar(c);
                tot.empresasCriadas++;
            }
            return c;
        }
    }

    private static boolean nomesParecidos(String a, String b) {
        String x = norm(a), y = norm(b);
        return x.equals(y) || x.contains(y) || y.contains(x) || x.split(" ")[0].equals(y.split(" ")[0]);
    }
}

package br.com.viriato.bi;

import br.com.viriato.cadastro.Cliente;
import br.com.viriato.cadastro.ClienteRepository;
import br.com.viriato.comum.NegocioException;
import br.com.viriato.conciliacao.ConciliacaoService;
import br.com.viriato.ged.NotaFiscalXml;
import br.com.viriato.ged.NotaFiscalXmlRepository;
import br.com.viriato.portal.AtendimentoService;
import br.com.viriato.processo.Processo;
import br.com.viriato.processo.ProcessoRepository;
import br.com.viriato.processo.StatusProcesso;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** Indicadores gerenciais do ano (BI): obrigações por mês, faturamento pelas notas, empresas por regime, comunicação e conciliação. */
@Service
public class BiService {
    public record Mes(int mes, long concluidas, long abertas, long atrasadas, BigDecimal saidas, BigDecimal entradas) {}
    public record Obrigacoes(long total, long concluidas, long abertas, long atrasadas, long canceladas, double taxaConclusao) {}
    public record Conciliacao(long conciliados, long pendentes, long ignorados) {}
    public record Painel(int ano, Instant geradoEm, long empresasAtivas, Map<String, Long> empresasPorRegime, Obrigacoes obrigacoes, List<Mes> meses,
                         AtendimentoService.Estatisticas atendimento, Conciliacao conciliacao) {}

    private final ProcessoRepository processos;
    private final ClienteRepository clientes;
    private final NotaFiscalXmlRepository notas;
    private final AtendimentoService atendimento;
    private final br.com.viriato.conciliacao.ConciliacaoContagem contagem;

    public BiService(ProcessoRepository processos, ClienteRepository clientes, NotaFiscalXmlRepository notas, AtendimentoService atendimento, br.com.viriato.conciliacao.ConciliacaoContagem contagem) {
        this.processos = processos; this.clientes = clientes; this.notas = notas; this.atendimento = atendimento; this.contagem = contagem;
    }

    public Painel painel(Long tid, int ano) {
        if (ano < 2000 || ano > 2100) throw new NegocioException("Ano inválido");
        LocalDate hoje = LocalDate.now();
        List<Cliente> ativos = clientes.findByTenantIdOrderByNome(tid).stream().filter(Cliente::isAtivo).toList();
        Map<String, Long> regimes = new LinkedHashMap<>();
        for (Cliente c : ativos) regimes.merge(c.getRegimeTributario() == null ? "NAO_INFORMADO" : c.getRegimeTributario().name(), 1L, Long::sum);

        long[] conc = new long[13], aber = new long[13], atra = new long[13];
        long canc = 0;
        for (Processo p : processos.findByTenantIdAndCompetenciaAno(tid, ano)) {
            Integer m = p.getCompetenciaMes();
            if (m == null || m < 1 || m > 12) continue;
            if (p.getStatus() == StatusProcesso.CONCLUIDO) conc[m]++;
            else if (p.getStatus() == StatusProcesso.CANCELADO) canc++;
            else { aber[m]++; if (p.getPrazoEtapa() != null && p.getPrazoEtapa().isBefore(hoje)) atra[m]++; }
        }
        BigDecimal[] saidas = new BigDecimal[13], entradas = new BigDecimal[13];
        for (int i = 1; i <= 12; i++) { saidas[i] = BigDecimal.ZERO; entradas[i] = BigDecimal.ZERO; }
        for (NotaFiscalXml n : notas.doTenantNoPeriodo(tid, LocalDate.of(ano, 1, 1), LocalDate.of(ano, 12, 31))) {
            if (n.getDataEmissao() == null || n.getValorTotal() == null) continue;
            int m = n.getDataEmissao().getMonthValue();
            if ("SAIDA".equals(n.getTipoOperacao())) saidas[m] = saidas[m].add(n.getValorTotal()); else if ("ENTRADA".equals(n.getTipoOperacao())) entradas[m] = entradas[m].add(n.getValorTotal());
        }
        List<Mes> meses = new ArrayList<>();
        long tc = 0, ta = 0, tt = 0;
        for (int i = 1; i <= 12; i++) { meses.add(new Mes(i, conc[i], aber[i], atra[i], saidas[i], entradas[i])); tc += conc[i]; ta += aber[i]; tt += atra[i]; }
        long total = tc + ta + canc;
        return new Painel(ano, Instant.now(), ativos.size(), regimes, new Obrigacoes(total, tc, ta, tt, canc, total == 0 ? 0 : Math.round(1000.0 * tc / (tc + ta == 0 ? 1 : tc + ta)) / 10.0),
                meses, atendimento.estatisticas(tid), contagem.contar(tid));
    }
}

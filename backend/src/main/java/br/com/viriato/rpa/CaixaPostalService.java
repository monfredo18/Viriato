package br.com.viriato.rpa;

import br.com.viriato.auditoria.AuditoriaService;
import br.com.viriato.cadastro.Cliente;
import br.com.viriato.cadastro.ClienteRepository;
import br.com.viriato.comum.Datas;
import br.com.viriato.comum.NaoEncontradoException;
import br.com.viriato.comum.NegocioException;
import br.com.viriato.crm.Documentos;
import br.com.viriato.notificacao.NotificacaoService;
import br.com.viriato.rpa.EnumsRpa.Criticidade;
import br.com.viriato.seguranca.UsuarioLogado;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Caixa postal fiscal (e-CAC, DTE estaduais e municipais). Robôs externos enviam as mensagens capturadas; uma INTIMACAO_CRITICA abre
 * sozinha um processo urgente no setor Fiscal e avisa os gestores e administradores.
 */
@Service
public class CaixaPostalService {
    public record Mensagem(Long empresaId, String cnpj, String origem, String assunto, String conteudoResumo, LocalDate dataCiencia, LocalDate prazoResposta,
                           Criticidade criticidade, String idExterno) {}
    public record MensagemDto(Long id, Long empresaId, String empresaNome, String origem, String assunto, String conteudoResumo, LocalDate dataCiencia,
                              LocalDate prazoResposta, Criticidade criticidade, boolean lida, Long processoGeradoId, Instant criadoEm, boolean duplicada) {}
    public record Lista(long naoLidas, List<MensagemDto> itens) {}

    private final CaixaPostalFiscalRepository repo;
    private final ClienteRepository clientes;
    private final NotificacaoService notificacoes;
    private final ProcessoAutomatico automatico;
    private final AuditoriaService auditoria;

    public CaixaPostalService(CaixaPostalFiscalRepository repo, ClienteRepository clientes, NotificacaoService notificacoes, ProcessoAutomatico automatico, AuditoriaService auditoria) {
        this.repo = repo;
        this.clientes = clientes;
        this.notificacoes = notificacoes;
        this.automatico = automatico;
        this.auditoria = auditoria;
    }

    private static String corta(String s, int max) { return s == null ? null : s.length() <= max ? s : s.substring(0, max); }

    @Transactional
    public MensagemDto registrar(UsuarioLogado quem, Mensagem m) {
        Long tid = quem.tenantId();
        if (m == null || m.assunto() == null || m.assunto().isBlank()) throw new NegocioException("Informe o assunto da mensagem");
        if (m.origem() == null || m.origem().isBlank()) throw new NegocioException("Informe a origem da mensagem (por exemplo, e-CAC)");
        Criticidade crit = m.criticidade() == null ? Criticidade.INFORMATIVA : m.criticidade();
        Cliente cli;
        if (m.empresaId() != null) cli = clientes.findByIdAndTenantId(m.empresaId(), tid).orElseThrow(() -> new NaoEncontradoException("Empresa"));
        else {
            String c = Documentos.digitos(m.cnpj());
            if (c.isEmpty()) throw new NegocioException("Informe a empresa (empresaId) ou o CNPJ");
            cli = clientes.findByTenantIdAndCnpj(tid, c).orElseThrow(() -> new NaoEncontradoException("Empresa com o CNPJ " + Documentos.formatarCnpj(c)));
        }
        String ext = m.idExterno() == null || m.idExterno().isBlank() ? null : corta(m.idExterno().trim(), 120);
        if (ext != null) {
            var igual = repo.findByTenantIdAndClienteIdAndIdExterno(tid, cli.getId(), ext);
            if (igual.isPresent()) return dto(igual.get(), cli.getNome(), true);   // o robô reenviou a mesma mensagem
        }
        CaixaPostalFiscal c = new CaixaPostalFiscal();
        c.setTenantId(tid);
        c.setClienteId(cli.getId());
        c.setOrigem(corta(m.origem().trim(), 60));
        c.setAssunto(corta(m.assunto().trim(), 300));
        c.setConteudoResumo(corta(m.conteudoResumo(), 4000));
        c.setDataCiencia(m.dataCiencia());
        c.setPrazoResposta(m.prazoResposta());
        c.setCriticidade(crit);
        c.setIdExterno(ext);
        c = repo.save(c);

        if (crit != Criticidade.INFORMATIVA) {
            String prazo = m.prazoResposta() == null ? "" : " Prazo de resposta: " + Datas.DATA.format(m.prazoResposta()) + ".";
            notificacoes.avisarGestao(tid, cli.getId(), cli.getNome(), (crit == Criticidade.INTIMACAO_CRITICA ? "INTIMAÇÃO CRÍTICA — " : "Alerta fiscal — ") + c.getAssunto(),
                    "Origem: " + c.getOrigem() + "." + prazo);
        }
        if (crit == Criticidade.INTIMACAO_CRITICA) {
            LocalDate hoje = Datas.hoje();
            LocalDate prazoProcesso = m.prazoResposta() != null && !m.prazoResposta().isBefore(hoje) ? m.prazoResposta() : hoje.plusDays(5);
            c.setProcessoGeradoId(automatico.abrir(ProcessoAutomatico.Tipo.INTIMACAO, tid, cli, "URGENTE — Intimação: " + corta(c.getAssunto(), 90), prazoProcesso,
                    "Aberto automaticamente pela caixa postal fiscal (" + c.getOrigem() + "): " + c.getAssunto()));
            c = repo.save(c);
        }
        auditoria.registrar(tid, quem.id(), "CAIXA_POSTAL_RECEBIDA", cli.getNome() + " — " + crit.name() + ": " + corta(c.getAssunto(), 120));
        return dto(c, cli.getNome(), false);
    }

    @Transactional(readOnly = true)
    public Lista listar(Long tid, Long clienteId, Criticidade crit, Boolean lida) {
        Map<Long, String> nomes = clientes.findByTenantIdOrderByNome(tid).stream().collect(Collectors.toMap(Cliente::getId, Cliente::getNome, (a, b) -> a));
        List<MensagemDto> itens = repo.findTop300ByTenantIdOrderByIdDesc(tid).stream()
                .filter(c -> clienteId == null || clienteId.equals(c.getClienteId()))
                .filter(c -> crit == null || c.getCriticidade() == crit)
                .filter(c -> lida == null || c.isLida() == lida)
                .map(c -> dto(c, nomes.getOrDefault(c.getClienteId(), "—"), false)).toList();
        return new Lista(repo.countByTenantIdAndLidaFalse(tid), itens);
    }

    @Transactional
    public MensagemDto marcarLida(UsuarioLogado quem, Long id, boolean lida) {
        CaixaPostalFiscal c = repo.findByIdAndTenantId(id, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Mensagem"));
        c.setLida(lida);
        repo.save(c);
        return dto(c, clientes.findByIdAndTenantId(c.getClienteId(), quem.tenantId()).map(Cliente::getNome).orElse("—"), false);
    }

    private static MensagemDto dto(CaixaPostalFiscal c, String empresa, boolean duplicada) {
        return new MensagemDto(c.getId(), c.getClienteId(), empresa, c.getOrigem(), c.getAssunto(), c.getConteudoResumo(), c.getDataCiencia(), c.getPrazoResposta(),
                c.getCriticidade(), c.isLida(), c.getProcessoGeradoId(), c.getCriadoEm(), duplicada);
    }
}

package br.com.viriato.matriz;

import br.com.viriato.cadastro.Cliente;
import br.com.viriato.cadastro.ClienteRepository;
import br.com.viriato.auditoria.AuditoriaService;
import br.com.viriato.comum.Datas;
import br.com.viriato.comum.NaoEncontradoException;
import br.com.viriato.comum.NegocioException;
import br.com.viriato.crm.Enums.RegimeTributario;
import br.com.viriato.matriz.EnumsMatriz.RegimeHistorico;
import br.com.viriato.seguranca.UsuarioLogado;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Grupos econômicos, código legado da planilha e histórico de regime tributário das empresas. */
@Service
public class CadastroMatrizService {
    public record GrupoDto(Long id, String nome, long empresas) {}
    public record RegimeDto(Long id, RegimeHistorico regime, LocalDate dataInicio, LocalDate dataFim, String observacao) {}
    public record RegimeReq(RegimeHistorico regime, LocalDate dataInicio, LocalDate dataFim, String observacao) {}
    public record EmpresaReq(Long grupoEconomicoId, boolean limparGrupo, String codigoLegado) {}

    private final GrupoEconomicoRepository grupos;
    private final HistoricoRegimeRepository historico;
    private final ClienteRepository clientes;
    private final AuditoriaService auditoria;

    public CadastroMatrizService(GrupoEconomicoRepository grupos, HistoricoRegimeRepository historico, ClienteRepository clientes, AuditoriaService auditoria) {
        this.grupos = grupos;
        this.historico = historico;
        this.clientes = clientes;
        this.auditoria = auditoria;
    }

    // ---------- grupos econômicos ----------

    @Transactional(readOnly = true)
    public List<GrupoDto> grupos(Long tid) {
        var cs = clientes.findByTenantIdOrderByNome(tid);
        return grupos.findByTenantIdOrderByNome(tid).stream().map(g -> new GrupoDto(g.getId(), g.getNome(), cs.stream().filter(c -> g.getId().equals(c.getGrupoEconomicoId())).count())).toList();
    }

    @Transactional
    public GrupoEconomico criarGrupo(UsuarioLogado quem, String nome) {
        GrupoEconomico g = acharOuCriar(quem.tenantId(), nome);
        auditoria.registrar(quem.tenantId(), quem.id(), "GRUPO_ECONOMICO", "Grupo \"" + g.getNome() + "\" criado");
        return g;
    }

    /** Devolve o grupo de mesmo nome (sem diferenciar maiúsculas) ou cria um novo; usado também pela importação da planilha. */
    @Transactional
    public GrupoEconomico acharOuCriar(Long tid, String nome) {
        String n = nome == null ? "" : nome.trim().replaceAll("\\s+", " ");
        if (n.isEmpty()) throw new NegocioException("Informe o nome do grupo");
        if (n.length() > 120) throw new NegocioException("O nome do grupo passa de 120 caracteres");
        return grupos.findByTenantIdAndNomeIgnoreCase(tid, n).orElseGet(() -> { var g = new GrupoEconomico(); g.setTenantId(tid); g.setNome(n); return grupos.save(g); });
    }

    @Transactional
    public GrupoDto renomear(UsuarioLogado quem, Long id, String nome) {
        GrupoEconomico g = grupos.findByIdAndTenantId(id, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Grupo econômico"));
        String n = nome == null ? "" : nome.trim();
        if (n.isEmpty() || n.length() > 120) throw new NegocioException("Informe o nome do grupo (até 120 caracteres)");
        var outro = grupos.findByTenantIdAndNomeIgnoreCase(quem.tenantId(), n);
        if (outro.isPresent() && !outro.get().getId().equals(id)) throw new NegocioException("Já existe um grupo com esse nome");
        g.setNome(n);
        grupos.save(g);
        auditoria.registrar(quem.tenantId(), quem.id(), "GRUPO_ECONOMICO", "Grupo renomeado para \"" + n + "\"");
        return new GrupoDto(g.getId(), g.getNome(), clientes.findByTenantIdOrderByNome(quem.tenantId()).stream().filter(c -> id.equals(c.getGrupoEconomicoId())).count());
    }

    @Transactional
    public void apagarGrupo(UsuarioLogado quem, Long id) {
        GrupoEconomico g = grupos.findByIdAndTenantId(id, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Grupo econômico"));
        for (Cliente c : clientes.findByTenantIdOrderByNome(quem.tenantId())) {
            if (id.equals(c.getGrupoEconomicoId())) { c.setGrupoEconomicoId(null); clientes.save(c); }
        }
        grupos.delete(g);
        auditoria.registrar(quem.tenantId(), quem.id(), "GRUPO_ECONOMICO", "Grupo \"" + g.getNome() + "\" apagado (as empresas ficaram sem grupo)");
    }

    @Transactional
    public void definirEmpresa(UsuarioLogado quem, Long clienteId, EmpresaReq r) {
        Cliente c = clientes.findByIdAndTenantId(clienteId, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Empresa"));
        if (r.limparGrupo()) c.setGrupoEconomicoId(null);
        else if (r.grupoEconomicoId() != null) c.setGrupoEconomicoId(grupos.findByIdAndTenantId(r.grupoEconomicoId(), quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Grupo econômico")).getId());
        if (r.codigoLegado() != null) {
            String cod = r.codigoLegado().trim();
            if (cod.length() > 30) throw new NegocioException("O código legado passa de 30 caracteres");
            c.setCodigoLegado(cod.isEmpty() ? null : cod);
        }
        clientes.save(c);
        auditoria.registrar(quem.tenantId(), quem.id(), "EMPRESA_GRUPO", c.getNome() + ": grupo e código legado atualizados");
    }

    // ---------- histórico de regime ----------

    @Transactional(readOnly = true)
    public List<RegimeDto> regimes(Long tid, Long clienteId) {
        clientes.findByIdAndTenantId(clienteId, tid).orElseThrow(() -> new NaoEncontradoException("Empresa"));
        return historico.findByClienteIdAndTenantIdOrderByDataInicioDesc(clienteId, tid).stream().map(h -> new RegimeDto(h.getId(), h.getRegime(), h.getDataInicio(), h.getDataFim(), h.getObservacao())).toList();
    }

    /** Novo período de regime: encerra o vigente no dia anterior ao início do novo (sem perder o que veio antes). */
    @Transactional
    public RegimeDto registrarRegime(UsuarioLogado quem, Long clienteId, RegimeReq r) {
        Cliente c = clientes.findByIdAndTenantId(clienteId, quem.tenantId()).orElseThrow(() -> new NaoEncontradoException("Empresa"));
        if (r.regime() == null || r.dataInicio() == null) throw new NegocioException("Informe o regime e a data de início");
        if (r.dataFim() != null && r.dataFim().isBefore(r.dataInicio())) throw new NegocioException("A data final não pode ser anterior à inicial");
        if (r.observacao() != null && r.observacao().length() > 500) throw new NegocioException("A observação passa de 500 caracteres");
        HistoricoRegime h = abrir(c, r.regime(), r.dataInicio(), r.dataFim(), r.observacao() == null || r.observacao().isBlank() ? null : r.observacao().trim());
        auditoria.registrar(quem.tenantId(), quem.id(), "REGIME_TRIBUTARIO", c.getNome() + ": regime " + r.regime() + " a partir de " + r.dataInicio().format(Datas.DATA));
        return new RegimeDto(h.getId(), h.getRegime(), h.getDataInicio(), h.getDataFim(), h.getObservacao());
    }

    /** Insere o período mantendo a linha do tempo coerente: o que começou antes e cobria a data nova é encerrado na véspera; o que começou no mesmo dia é substituído; sem data final, vai até a véspera do próximo período. */
    private HistoricoRegime abrir(Cliente c, RegimeHistorico regime, LocalDate inicio, LocalDate fim, String obs) {
        LocalDate proximo = null;
        for (HistoricoRegime h : historico.findByClienteIdAndTenantIdOrderByDataInicioDesc(c.getId(), c.getTenantId())) {
            if (h.getDataInicio().equals(inicio)) historico.delete(h);   // correção no mesmo dia
            else if (h.getDataInicio().isBefore(inicio)) {
                if (h.getDataFim() == null || !h.getDataFim().isBefore(inicio)) { h.setDataFim(inicio.minusDays(1)); historico.save(h); }
            } else if (proximo == null || h.getDataInicio().isBefore(proximo)) proximo = h.getDataInicio();
        }
        HistoricoRegime h = new HistoricoRegime();
        h.setTenantId(c.getTenantId());
        h.setClienteId(c.getId());
        h.setRegime(regime);
        h.setDataInicio(inicio);
        h.setDataFim(fim != null ? fim : proximo == null ? null : proximo.minusDays(1));
        h.setObservacao(obs);
        return historico.save(h);
    }

    /** Chamado depois de salvar a ficha fiscal: se o regime mudou, abre um novo período (e encerra o anterior). */
    @Transactional
    public void sincronizar(Cliente c) {
        RegimeHistorico atual = deRegime(c.getRegimeTributario());
        if (atual == null || c.getId() == null) return;
        var aberto = historico.findFirstByClienteIdAndTenantIdAndDataFimIsNullOrderByDataInicioDesc(c.getId(), c.getTenantId());
        if (aberto.isPresent() && aberto.get().getRegime() == atual) return;
        abrir(c, atual, Datas.hoje(), null, aberto.isPresent() ? "Regime alterado na ficha fiscal" : "Regime informado na ficha fiscal");
    }

    public static RegimeHistorico deRegime(RegimeTributario r) {
        if (r == null) return null;
        return switch (r) { case MEI, SIMPLES_NACIONAL -> RegimeHistorico.SN; case LUCRO_PRESUMIDO -> RegimeHistorico.LP; case LUCRO_REAL -> RegimeHistorico.LR; case IMUNE_ISENTA -> RegimeHistorico.IMUNE; };
    }

    /** Regime da empresa numa data (consulta ao histórico); vazio se não houver período cobrindo a data. */
    @Transactional(readOnly = true)
    public RegimeHistorico regimeEm(Long tid, Long clienteId, LocalDate data) {
        return historico.findByClienteIdAndTenantIdOrderByDataInicioDesc(clienteId, tid).stream()
                .filter(h -> !h.getDataInicio().isAfter(data) && (h.getDataFim() == null || !h.getDataFim().isBefore(data))).map(HistoricoRegime::getRegime).findFirst().orElse(null);
    }
}

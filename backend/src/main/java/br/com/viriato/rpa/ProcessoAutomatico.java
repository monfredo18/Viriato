package br.com.viriato.rpa;

import br.com.viriato.cadastro.Cliente;
import br.com.viriato.cadastro.Entrega;
import br.com.viriato.cadastro.EntregaRepository;
import br.com.viriato.cadastro.Setor;
import br.com.viriato.cadastro.SetorRepository;
import br.com.viriato.processo.ProcessoService;
import java.time.LocalDate;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Abre processos de regularização e de resposta a intimação a partir de certidões e da caixa postal. A entrega vem do nome configurado
 * ({@code viriato.rpa.entrega-regularizacao} e {@code viriato.rpa.entrega-intimacao}) e, na falta dela, da primeira entrega ativa do setor
 * "Fiscal". Sem nenhuma das duas, só o aviso é enviado e nenhum processo é aberto.
 */
@Component
class ProcessoAutomatico {
    private static final Logger log = LoggerFactory.getLogger(ProcessoAutomatico.class);

    private final EntregaRepository entregas;
    private final SetorRepository setores;
    private final ProcessoService processos;
    private final String entregaRegularizacao;
    private final String entregaIntimacao;

    ProcessoAutomatico(EntregaRepository entregas, SetorRepository setores, ProcessoService processos,
                       @Value("${viriato.rpa.entrega-regularizacao:Regularização fiscal}") String entregaRegularizacao,
                       @Value("${viriato.rpa.entrega-intimacao:Intimação fiscal}") String entregaIntimacao) {
        this.entregas = entregas;
        this.setores = setores;
        this.processos = processos;
        this.entregaRegularizacao = entregaRegularizacao;
        this.entregaIntimacao = entregaIntimacao;
    }

    enum Tipo { REGULARIZACAO, INTIMACAO }

    Long abrir(Tipo tipo, Long tid, Cliente cliente, String titulo, LocalDate prazo, String origem) {
        Optional<Entrega> e = entregaPara(tipo, tid);
        if (e.isEmpty()) return null;
        var hoje = br.com.viriato.comum.Datas.hoje();
        try {
            return processos.criarAutomatico(tid, cliente, e.get(), null, prazo, hoje.getYear(), hoje.getMonthValue(), null, titulo, origem);
        } catch (RuntimeException ex) {
            log.warn("Não consegui abrir o processo automático ({}): {}", tipo, ex.getMessage());
            return null;
        }
    }

    private Optional<Entrega> entregaPara(Tipo tipo, Long tid) {
        String nome = tipo == Tipo.INTIMACAO ? entregaIntimacao : entregaRegularizacao;
        var todas = entregas.findByTenantIdOrderByNome(tid).stream().filter(Entrega::isAtivo).filter(x -> x.getSetorDonoId() != null).toList();
        Optional<Entrega> porNome = todas.stream().filter(x -> x.getNome().equalsIgnoreCase(nome)).findFirst();
        if (porNome.isPresent()) return porNome;
        Optional<Long> fiscal = setores.findByTenantIdOrderByNome(tid).stream().filter(Setor::isAtivo).filter(s -> s.getNome().equalsIgnoreCase("Fiscal")).map(Setor::getId).findFirst();
        return fiscal.flatMap(id -> todas.stream().filter(x -> id.equals(x.getSetorDonoId())).findFirst());
    }
}

package br.com.viriato.conciliacao;

import br.com.viriato.bi.BiService;
import org.springframework.stereotype.Component;

/** Contagem de lançamentos por situação, para o BI. */
@Component
public class ConciliacaoContagem {
    private final ExtratoLancamentoRepository lancamentos;

    ConciliacaoContagem(ExtratoLancamentoRepository lancamentos) { this.lancamentos = lancamentos; }

    public BiService.Conciliacao contar(Long tenantId) {
        return new BiService.Conciliacao(lancamentos.countByTenantIdAndStatus(tenantId, ExtratoLancamento.Status.CONCILIADO),
                lancamentos.countByTenantIdAndStatus(tenantId, ExtratoLancamento.Status.PENDENTE), lancamentos.countByTenantIdAndStatus(tenantId, ExtratoLancamento.Status.IGNORADO));
    }
}

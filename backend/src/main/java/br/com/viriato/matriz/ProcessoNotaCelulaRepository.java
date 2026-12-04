package br.com.viriato.matriz;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessoNotaCelulaRepository extends JpaRepository<ProcessoNotaCelula, Long> {
    List<ProcessoNotaCelula> findByProcessoIdAndTenantIdOrderByIdDesc(Long processoId, Long tenantId);
    List<ProcessoNotaCelula> findByTenantIdAndProcessoIdInOrderByIdDesc(Long tenantId, Collection<Long> processoIds);
    Optional<ProcessoNotaCelula> findByIdAndProcessoIdAndTenantId(Long id, Long processoId, Long tenantId);
    boolean existsByProcessoIdAndTipoAndConteudo(Long processoId, EnumsMatriz.TipoNota tipo, String conteudo);
}

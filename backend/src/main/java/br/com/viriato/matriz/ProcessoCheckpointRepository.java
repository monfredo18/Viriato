package br.com.viriato.matriz;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessoCheckpointRepository extends JpaRepository<ProcessoCheckpoint, Long> {
    Optional<ProcessoCheckpoint> findByProcessoIdAndTenantId(Long processoId, Long tenantId);
    List<ProcessoCheckpoint> findByTenantIdAndProcessoIdIn(Long tenantId, Collection<Long> processoIds);
}

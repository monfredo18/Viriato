package br.com.viriato.matriz;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HistoricoRegimeRepository extends JpaRepository<HistoricoRegime, Long> {
    List<HistoricoRegime> findByClienteIdAndTenantIdOrderByDataInicioDesc(Long clienteId, Long tenantId);
    Optional<HistoricoRegime> findFirstByClienteIdAndTenantIdAndDataFimIsNullOrderByDataInicioDesc(Long clienteId, Long tenantId);
}

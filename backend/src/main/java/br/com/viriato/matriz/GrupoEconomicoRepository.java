package br.com.viriato.matriz;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GrupoEconomicoRepository extends JpaRepository<GrupoEconomico, Long> {
    List<GrupoEconomico> findByTenantIdOrderByNome(Long tenantId);
    Optional<GrupoEconomico> findByIdAndTenantId(Long id, Long tenantId);
    Optional<GrupoEconomico> findByTenantIdAndNomeIgnoreCase(Long tenantId, String nome);
}

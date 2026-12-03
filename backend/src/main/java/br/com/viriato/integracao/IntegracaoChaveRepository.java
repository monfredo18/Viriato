package br.com.viriato.integracao;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IntegracaoChaveRepository extends JpaRepository<IntegracaoChave, Long> {
    Optional<IntegracaoChave> findByChaveHashAndAtivaTrue(String hash);
    List<IntegracaoChave> findByTenantIdOrderByIdDesc(Long tenantId);
    Optional<IntegracaoChave> findByIdAndTenantId(Long id, Long tenantId);
}

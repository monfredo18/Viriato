package br.com.viriato.rpa;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CaixaPostalFiscalRepository extends JpaRepository<CaixaPostalFiscal, Long> {
    List<CaixaPostalFiscal> findTop300ByTenantIdOrderByIdDesc(Long tenantId);
    Optional<CaixaPostalFiscal> findByIdAndTenantId(Long id, Long tenantId);
    Optional<CaixaPostalFiscal> findByTenantIdAndClienteIdAndIdExterno(Long tenantId, Long clienteId, String idExterno);
    long countByTenantIdAndLidaFalse(Long tenantId);
}

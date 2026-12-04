package br.com.viriato.comunicacao;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface ConfigEmailRepository extends JpaRepository<ConfigEmail, Long> {
    Optional<ConfigEmail> findByTenantId(Long tenantId);
}

interface ConfigWhatsappRepository extends JpaRepository<ConfigWhatsapp, Long> {
    Optional<ConfigWhatsapp> findByTenantId(Long tenantId);
}

interface MensagemSaidaRepository extends JpaRepository<MensagemSaida, Long> {
    List<MensagemSaida> findTop100ByTenantIdOrderByIdDesc(Long tenantId);
    List<MensagemSaida> findTop100ByTenantIdAndClienteIdOrderByIdDesc(Long tenantId, Long clienteId);
}

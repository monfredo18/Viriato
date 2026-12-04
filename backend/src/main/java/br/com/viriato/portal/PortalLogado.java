package br.com.viriato.portal;

/** Identidade de quem está no portal: um e-mail de contato de uma empresa atendida. */
public record PortalLogado(Long tenantId, Long clienteId, String email) {}

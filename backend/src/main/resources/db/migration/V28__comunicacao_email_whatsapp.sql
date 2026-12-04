-- Fase 6: comunicação com o cliente. Servidor de e-mail e WhatsApp configurados só pelo administrador; cada mensagem fica registrada.

CREATE TABLE config_email (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id       BIGINT       NOT NULL,
  provedor        VARCHAR(30)  NOT NULL DEFAULT 'OUTRO',
  servidor        VARCHAR(200) NOT NULL,
  porta           INT          NOT NULL DEFAULT 587,
  seguranca       VARCHAR(10)  NOT NULL DEFAULT 'STARTTLS',
  usuario         VARCHAR(200) NOT NULL,
  senha_cifrada   VARCHAR(1000) NULL,
  remetente       VARCHAR(200) NOT NULL,
  nome_remetente  VARCHAR(120) NULL,
  ativo           BOOLEAN      NOT NULL DEFAULT TRUE,
  atualizado_em   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  atualizado_por  BIGINT       NULL,
  CONSTRAINT uk_config_email_tenant UNIQUE (tenant_id)
);

CREATE TABLE config_whatsapp (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id       BIGINT       NOT NULL,
  url_api         VARCHAR(500) NOT NULL,
  token_cifrado   VARCHAR(1000) NULL,
  numero_origem   VARCHAR(30)  NULL,
  ativo           BOOLEAN      NOT NULL DEFAULT TRUE,
  atualizado_em   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  atualizado_por  BIGINT       NULL,
  CONSTRAINT uk_config_whatsapp_tenant UNIQUE (tenant_id)
);

CREATE TABLE mensagem_saida (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id     BIGINT        NOT NULL,
  canal         VARCHAR(10)   NOT NULL,
  destinatario  VARCHAR(200)  NOT NULL,
  assunto       VARCHAR(200)  NULL,
  corpo         VARCHAR(4000) NOT NULL,
  status        VARCHAR(12)   NOT NULL,
  erro          VARCHAR(500)  NULL,
  cliente_id    BIGINT        NULL,
  processo_id   BIGINT        NULL,
  enviado_por   BIGINT        NULL,
  criado_em     TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX ix_mensagem_saida_tenant ON mensagem_saida (tenant_id, criado_em);
CREATE INDEX ix_mensagem_saida_cliente ON mensagem_saida (tenant_id, cliente_id);

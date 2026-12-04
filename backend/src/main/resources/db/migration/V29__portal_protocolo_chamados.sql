-- Fase 6: portal do cliente (link mágico), protocolo de entrega e chamados.

-- Convites por link mágico: uso único e validade curta. Só o hash do token é guardado.
CREATE TABLE portal_convite (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id   BIGINT       NOT NULL,
  cliente_id  BIGINT       NOT NULL,
  contato_id  BIGINT       NULL,
  email       VARCHAR(200) NOT NULL,
  token_hash  VARCHAR(64)  NOT NULL,
  expira_em   TIMESTAMP    NOT NULL,
  usado_em    TIMESTAMP    NULL,
  criado_por  BIGINT       NULL,
  criado_em   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uk_portal_convite UNIQUE (token_hash)
);
CREATE INDEX ix_portal_convite_cliente ON portal_convite (tenant_id, cliente_id);

-- Sessão do cliente no portal (token opaco, só o hash fica guardado).
CREATE TABLE portal_sessao (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id   BIGINT       NOT NULL,
  cliente_id  BIGINT       NOT NULL,
  email       VARCHAR(200) NOT NULL,
  token_hash  VARCHAR(64)  NOT NULL,
  expira_em   TIMESTAMP    NOT NULL,
  revogada    BOOLEAN      NOT NULL DEFAULT FALSE,
  criado_em   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uk_portal_sessao UNIQUE (token_hash)
);

-- Protocolo de entrega: prova de que um documento foi enviado ao cliente, visto e confirmado por ele.
CREATE TABLE protocolo_entrega (
  id                   BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id            BIGINT        NOT NULL,
  cliente_id           BIGINT        NOT NULL,
  documento_id         BIGINT        NOT NULL,
  processo_id          BIGINT        NULL,
  codigo               VARCHAR(30)   NULL,
  titulo               VARCHAR(200)  NOT NULL,
  mensagem             VARCHAR(2000) NULL,
  hash_arquivo         VARCHAR(64)   NULL,
  enviado_por          BIGINT        NULL,
  enviado_em           TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  visualizado_em       TIMESTAMP     NULL,
  confirmado_em        TIMESTAMP     NULL,
  confirmado_por_email VARCHAR(200)  NULL,
  confirmado_ip        VARCHAR(64)   NULL
);
CREATE INDEX ix_protocolo_cliente ON protocolo_entrega (tenant_id, cliente_id);

-- Chamados (tickets) do cliente e do escritório.
CREATE TABLE chamado (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id       BIGINT       NOT NULL,
  cliente_id      BIGINT       NOT NULL,
  assunto         VARCHAR(200) NOT NULL,
  status          VARCHAR(15)  NOT NULL DEFAULT 'ABERTO',
  origem          VARCHAR(10)  NOT NULL,
  email_contato   VARCHAR(200) NULL,
  responsavel_id  BIGINT       NULL,
  criado_em       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  atualizado_em   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX ix_chamado_tenant ON chamado (tenant_id, status);
CREATE INDEX ix_chamado_cliente ON chamado (tenant_id, cliente_id);

CREATE TABLE chamado_mensagem (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id   BIGINT        NOT NULL,
  chamado_id  BIGINT        NOT NULL,
  autor_tipo  VARCHAR(10)   NOT NULL,
  autor_id    BIGINT        NULL,
  autor_nome  VARCHAR(150)  NOT NULL,
  texto       VARCHAR(4000) NOT NULL,
  criado_em   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX ix_chamado_mensagem ON chamado_mensagem (tenant_id, chamado_id);

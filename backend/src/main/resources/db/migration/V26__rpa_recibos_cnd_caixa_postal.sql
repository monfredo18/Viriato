-- Fase 5: automação fiscal (RPA). Baixa automática por recibos, certidões negativas e caixa postal fiscal.

-- Expressão regular (sem diferenciar maiúsculas) que identifica o recibo desta obrigação no texto do PDF. Vazia: o motor usa palavras-chave pelo nome.
ALTER TABLE obrigacao_modelo ADD COLUMN padrao_recibo VARCHAR(500) NULL;

-- Chaves de integração: robôs externos enviam recibos, certidões e mensagens com X-API-Key. Só o hash é guardado.
CREATE TABLE integracao_chave (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id   BIGINT       NOT NULL,
  nome        VARCHAR(120) NOT NULL,
  prefixo     VARCHAR(12)  NOT NULL,
  chave_hash  VARCHAR(64)  NOT NULL,
  ativa       BOOLEAN      NOT NULL DEFAULT TRUE,
  criada_por  BIGINT       NULL,
  criado_em   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  ultimo_uso  TIMESTAMP    NULL,
  CONSTRAINT uk_integracao_chave UNIQUE (chave_hash)
);
CREATE INDEX ix_integracao_chave_tenant ON integracao_chave (tenant_id);

-- Certidões negativas de débito: uma linha por empresa e esfera, sempre com a última situação conhecida.
CREATE TABLE cliente_cnd (
  id                BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id         BIGINT       NOT NULL,
  cliente_id        BIGINT       NOT NULL,
  esfera            VARCHAR(20)  NOT NULL,
  situacao          VARCHAR(30)  NOT NULL,
  codigo_controle   VARCHAR(100) NULL,
  data_emissao      DATE         NULL,
  data_validade     DATE         NULL,
  documento_id      BIGINT       NULL,
  ultima_verificacao TIMESTAMP   NULL,
  alertado_como     VARCHAR(40)  NULL,
  processo_gerado_id BIGINT      NULL,
  criado_em         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uk_cnd_cliente_esfera UNIQUE (cliente_id, esfera),
  CONSTRAINT fk_cnd_cliente FOREIGN KEY (cliente_id) REFERENCES cliente (id) ON DELETE CASCADE,
  CONSTRAINT fk_cnd_documento FOREIGN KEY (documento_id) REFERENCES documento (id) ON DELETE SET NULL
);
CREATE INDEX ix_cnd_tenant ON cliente_cnd (tenant_id);

-- Mensagens e intimações capturadas do e-CAC e dos domicílios eletrônicos estaduais e municipais.
CREATE TABLE caixa_postal_fiscal (
  id                 BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id          BIGINT       NOT NULL,
  cliente_id         BIGINT       NOT NULL,
  origem             VARCHAR(60)  NOT NULL,
  assunto            VARCHAR(300) NOT NULL,
  conteudo_resumo    TEXT         NULL,
  data_ciencia       DATE         NULL,
  prazo_resposta     DATE         NULL,
  criticidade        VARCHAR(20)  NOT NULL,
  lida               BOOLEAN      NOT NULL DEFAULT FALSE,
  processo_gerado_id BIGINT       NULL,
  id_externo         VARCHAR(120) NULL,
  criado_em          TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uk_caixa_externo UNIQUE (tenant_id, cliente_id, id_externo),
  CONSTRAINT fk_caixa_cliente FOREIGN KEY (cliente_id) REFERENCES cliente (id) ON DELETE CASCADE
);
CREATE INDEX ix_caixa_tenant ON caixa_postal_fiscal (tenant_id, lida);

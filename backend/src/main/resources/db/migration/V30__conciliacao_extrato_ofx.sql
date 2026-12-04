-- Fase 7: extratos bancários (OFX) e conciliação com as notas fiscais.

CREATE TABLE extrato_importacao (
  id                BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id         BIGINT       NOT NULL,
  cliente_id        BIGINT       NOT NULL,
  arquivo_hash      VARCHAR(64)  NOT NULL,
  banco             VARCHAR(30)  NULL,
  conta             VARCHAR(40)  NULL,
  data_inicio       DATE         NULL,
  data_fim          DATE         NULL,
  total_lancamentos INT          NOT NULL DEFAULT 0,
  novos             INT          NOT NULL DEFAULT 0,
  importado_por     BIGINT       NULL,
  criado_em         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uk_extrato_importacao UNIQUE (tenant_id, cliente_id, arquivo_hash)
);

CREATE TABLE extrato_lancamento (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id      BIGINT        NOT NULL,
  cliente_id     BIGINT        NOT NULL,
  importacao_id  BIGINT        NOT NULL,
  conta          VARCHAR(40)   NOT NULL DEFAULT '',
  fitid          VARCHAR(80)   NOT NULL,
  data           DATE          NOT NULL,
  valor          DECIMAL(15,2) NOT NULL,
  descricao      VARCHAR(255)  NULL,
  status         VARCHAR(12)   NOT NULL DEFAULT 'PENDENTE',
  nota_id        BIGINT        NULL,
  criterio       VARCHAR(10)   NULL,
  conciliado_por BIGINT        NULL,
  conciliado_em  TIMESTAMP     NULL,
  CONSTRAINT uk_extrato_lancamento UNIQUE (tenant_id, cliente_id, conta, fitid)
);
CREATE INDEX ix_extrato_lancamento_busca ON extrato_lancamento (tenant_id, cliente_id, data);

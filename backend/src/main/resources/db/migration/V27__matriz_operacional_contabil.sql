-- Matriz operacional do setor Contábil: grupos econômicos, histórico de regime, status de aplicabilidade por obrigação,
-- checkpoints de transmissão e notas rápidas por célula.

CREATE TABLE grupos_economicos (
  id        BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT       NOT NULL,
  nome      VARCHAR(120) NOT NULL,
  criado_em TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uk_grupos_economicos UNIQUE (tenant_id, nome)
);

ALTER TABLE cliente ADD COLUMN grupo_economico_id BIGINT NULL;
ALTER TABLE cliente ADD COLUMN codigo_legado VARCHAR(30) NULL;
ALTER TABLE cliente ADD CONSTRAINT fk_cliente_grupo FOREIGN KEY (grupo_economico_id) REFERENCES grupos_economicos (id) ON DELETE SET NULL;

CREATE TABLE historico_regime_tributario (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id   BIGINT       NOT NULL,
  cliente_id  BIGINT       NOT NULL,
  regime      VARCHAR(10)  NOT NULL,
  data_inicio DATE         NOT NULL,
  data_fim    DATE         NULL,
  observacao  VARCHAR(500) NULL,
  criado_em   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_hist_regime_cliente FOREIGN KEY (cliente_id) REFERENCES cliente (id) ON DELETE CASCADE
);
CREATE INDEX ix_hist_regime_cliente ON historico_regime_tributario (cliente_id, data_inicio);

-- ATIVA, NAO_OBRIGADA, SEM_MOVIMENTO, INATIVA, PARALISADA, BAIXADA, ARQUIVO_MORTO: qualquer valor diferente de ATIVA não gera processo.
ALTER TABLE cliente_obrigacao ADD COLUMN status_aplicabilidade VARCHAR(20) NOT NULL DEFAULT 'ATIVA';

-- Um conjunto de metadados de transmissão por processo (preenchível à mão, pela planilha ou, no futuro, pelos leitores de recibo, CND e caixa postal).
CREATE TABLE processo_checkpoint (
  id                       BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id                BIGINT        NOT NULL,
  processo_id              BIGINT        NOT NULL,
  etapa_arquivo            VARCHAR(12)   NULL,
  data_transmissao         DATE          NULL,
  numero_recibo            VARCHAR(200)  NULL,
  tipo_certificado_usado   VARCHAR(12)   NULL,
  status_processamento     VARCHAR(14)   NULL,
  situacao_fiscal_resumo   VARCHAR(500)  NULL,
  pendencias_detalhadas    TEXT          NULL,
  conferido_por_id         BIGINT        NULL,
  data_conferencia         DATE          NULL,
  origem                   VARCHAR(20)   NULL,
  atualizado_em            TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uk_checkpoint_processo UNIQUE (processo_id),
  CONSTRAINT fk_checkpoint_processo FOREIGN KEY (processo_id) REFERENCES processo (id) ON DELETE CASCADE
);

CREATE TABLE processo_notas_celula (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id        BIGINT        NOT NULL,
  processo_id      BIGINT        NOT NULL,
  campo_referencia VARCHAR(40)   NOT NULL,
  autor_id         BIGINT        NULL,
  conteudo         VARCHAR(2000) NOT NULL,
  tipo             VARCHAR(20)   NOT NULL,
  resolvido_em     TIMESTAMP     NULL,
  resolvido_por_id BIGINT        NULL,
  criado_em        TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_nota_celula_processo FOREIGN KEY (processo_id) REFERENCES processo (id) ON DELETE CASCADE
);
CREATE INDEX ix_nota_celula_processo ON processo_notas_celula (processo_id);

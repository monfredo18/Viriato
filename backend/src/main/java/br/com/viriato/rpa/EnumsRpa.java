package br.com.viriato.rpa;

public final class EnumsRpa {
    private EnumsRpa() {}

    public enum EsferaCnd { FEDERAL_PGFN, ESTADUAL, MUNICIPAL, FGTS, TRABALHISTA }
    public enum SituacaoCnd { NEGATIVA, POSITIVA_COM_EFEITO_NEGATIVA, POSITIVA, IRREGULAR_PENDENTE }
    public enum Criticidade { INFORMATIVA, ALERTA, INTIMACAO_CRITICA }
}

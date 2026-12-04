package br.com.viriato.matriz;

public final class EnumsMatriz {
    private EnumsMatriz() {}

    /** Só ATIVA gera processos; as demais evitam pendências e atrasos falsos (a célula fica cinza). */
    public enum StatusAplicabilidade { ATIVA, NAO_OBRIGADA, SEM_MOVIMENTO, INATIVA, PARALISADA, BAIXADA, ARQUIVO_MORTO }
    public enum RegimeHistorico { SN, LP, LR, IMUNE, ISENTA }
    public enum EtapaArquivo { PENDENTE, GERADO, RETIFICAR }
    public enum TipoCertificado { PROPRIO, PROCURACAO, NAO_POSSUI }
    public enum StatusProcessamento { AGUARDANDO, PROCESSADA, EM_MALHA, COM_PENDENCIA }
    public enum TipoNota { OBSERVACAO, COBRANCA_CLIENTE, PENDENCIA_FISCAL, HISTORICO }
    /** SEM_INICIO: célula ainda sem movimento (sem cor). */
    public enum Semaforo { VERDE, AMARELO, VERMELHO, CINZA, SEM_INICIO }
}

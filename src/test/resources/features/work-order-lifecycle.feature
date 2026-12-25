# language: pt
Funcionalidade: Fluxo assíncrono da ordem de serviço
  A OS coordena orçamento, reserva, execução e pagamento por eventos duráveis.

  Cenário: Aprovação, execução, cobrança e entrega
    Dado uma OS recém-aberta
    Quando o Billing cria o orçamento e reserva as peças
    E o cliente aprova e a execução termina
    E o Billing emite a cobrança e confirma o pagamento
    Então a OS fica entregue com pagamento confirmado

  Cenário: Pagamento recusado mantém a OS concluída e bloqueia a entrega
    Dado uma OS recém-aberta
    Quando o Billing cria o orçamento e reserva as peças
    E o cliente aprova e a execução termina
    E o Billing emite a cobrança e informa que o pagamento foi recusado
    Então a OS continua concluída com pagamento recusado e a entrega bloqueada

  Cenário: Orçamento recusado por peça indisponível
    Dado uma OS recém-aberta
    Quando o Billing informa que falta uma peça
    Então o orçamento fica marcado como falho

  Cenário: Falta de peça na reserva mantém a OS em diagnóstico
    Dado uma OS recém-aberta
    Quando a oficina envia o orçamento e o Billing o cancela por falta de peça
    Então a OS continua em diagnóstico e exibe o motivo da falta de peça

  Cenário: Cliente recusa o orçamento
    Dado uma OS com orçamento aguardando aprovação
    Quando o cliente recusa o orçamento
    Então a OS é concluída com cancelamento por recusa

  Cenário: Orçamento expira antes da aprovação
    Dado uma OS com orçamento aguardando aprovação
    Quando o orçamento expira
    Então a OS é concluída com cancelamento por expiração

  Cenário: Mensagem duplicada não duplica efeitos
    Dado uma OS recém-aberta
    Quando o mesmo evento de orçamento é entregue duas vezes
    Então o evento é registrado uma única vez

  Cenário: Falha da execução exige revisão manual sem cancelar a OS
    Dado uma OS com orçamento aguardando aprovação
    Quando a execução falha depois de iniciada
    Então a OS permanece em execução e exibe o motivo para revisão manual

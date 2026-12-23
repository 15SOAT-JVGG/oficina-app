# Contratos provisórios de eventos (issues #109–#116)

Schemas e exemplos v1 são espelhados nos repositórios produtores e consumidores e validados por testes de contrato.
O Billing é dono do catálogo, orçamento e decisão; Execution é dono da reserva e fila; OS mantém apenas a projeção
da ordem. Nenhum serviço consulta o banco de outro.

| Evento | Produtor | Consumidor | Efeito |
| --- | --- | --- | --- |
| `work-order.opened` | OS | Billing | Cria o orçamento assíncrono. Inclui `customerId`, `customerEmail`, serviços e peças; nunca CPF ou token. |
| `estimate.created` / `estimate.creation-failed` | Billing | OS | Atualiza a projeção inicial do orçamento. |
| `work-order.estimate-submission-requested` | OS | Execution | Solicita reserva com `partId` extraído do snapshot validado pelo Billing e `reservationId = estimateId`. |
| `parts.reserved` | Execution | OS, Billing | Confirma reserva. Não muda o status da OS. |
| `estimate.cancelled` | Billing | OS | Registra falha de orçamento/reserva; a OS continua em diagnóstico. |
| `estimate.sent-to-customer` | Billing | OS | Só após `parts.reserved`; a OS entra em `WAITING_APPROVAL`. `causationId` deve apontar ao `parts.reserved` persistido. |
| `execution.enqueued` | Execution | OS | Após aprovação e reserva, a OS passa a `IN_PROGRESS`. |
| `estimate.expired` | Billing | Execution | Expira o orçamento sem decisão; não altera diretamente o status da OS. |
| `execution.completed` | Execution | OS | Conclui a OS; `data.finalAmount` opcional substitui o valor estimado e dispara o e-mail de acompanhamento. |
| `execution.failed` | Execution | OS | Marca em revisão manual uma OS em `IN_PROGRESS`; não cancela nem conclui o serviço. O evento exige `estimateId`, `code` e `reason`, e sua causa deve ser o evento `execution.enqueued` correspondente. |
| `billing.charge-issued` | Billing | OS | Projeta cobrança pendente após `execution.completed`; confirma OS, saga, correlação, orçamento, valor e moeda. |
| `payment.confirmed` | Billing | OS | Libera entrega após a cobrança emitida correspondente; `causationId` referencia o `billing.charge-issued`. |
| `payment.declined` | Billing | OS | Registra o pagamento recusado; a OS continua concluída e a entrega, bloqueada. `causationId` referencia o `billing.charge-issued`. |
| `parts.released` | Execution | OS | Confirma a liberação: `CUSTOMER_REJECTION` conclui a OS com motivo público `recusa`; `ESTIMATE_EXPIRED` conclui com motivo público `expiração`. |

O envelope de todo evento tem `eventId`, `type`, `version`, `sagaId`, `correlationId`, `causationId`, `workOrderId`,
`occurredAt` e `data`, conforme #106. `traceparent` é atributo SNS/SQS, não campo JSON. FIFO agrupa por `workOrderId`;
inbox por `eventId` segue obrigatória. Eventos sem projeção correspondente ou que cheguem antes da dependência local
falham sem ACK para que a fila os retente. Um evento com projeção existente, mas sem estado/causa compatível, também
não altera a OS.

`execution.enqueued` e `parts.released` têm `causationId` não nulo, mas a OS não consome os eventos Billing
`estimate.approved`/`estimate.rejected` e portanto não consegue comparar esse ID remoto com sua inbox. O mesmo vale para
`estimate.cancelled`, causado pelo `parts.reservation-failed` do Execution. Para esses
resultados, a OS valida envelope, saga, correlação, OS, orçamento, reserva e estado prévio. O gateway mantém o tracking
público no OS e encaminha as rotas de decisão para Billing e as rotas de fila, mão de obra e encerramento para Execution.

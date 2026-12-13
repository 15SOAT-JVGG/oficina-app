# Mensageria AWS do OS Service

O Terraform desta pasta provisiona o tópico SNS FIFO de saída, a fila SQS FIFO de entrada, sua DLQ, políticas TLS/redrive, assinaturas e alarmes CloudWatch. A fila recebe eventos de Billing e Execution com filtros pelo campo `type` do envelope.

O state é isolado em `oficina-app/<ambiente>/messaging/terraform.tfstate`. Use o workflow manual `SQS/SNS Terraform` em `homolog` para homologação. A primeira aplicação pode deixar as assinaturas pendentes até os tópicos dos outros serviços existirem; configure as variáveis do Environment `homolog` `BILLING_EVENTS_SNS_TOPIC_ARN` e `EXECUTION_EVENTS_SNS_TOPIC_ARN` e rode `apply` novamente.

A fila retém mensagens por quatro dias; a DLQ, por 14 dias. Long polling é de 20 s, visibility timeout de 120 s, e mensagens não processadas cinco vezes vão para a DLQ. O alarme de DLQ e o de idade são indicadores CloudWatch sem notificação externa configurada. O redrive deve ser operacionalmente validado antes de repetir eventos antigos.

Os pods usam a `LabRole` compartilhada do Learner Lab. Esse acesso não isola permissões entre serviços; a configuração do cluster e a simulação IAM documentam essa limitação.

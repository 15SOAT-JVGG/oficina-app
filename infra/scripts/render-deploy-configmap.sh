#!/usr/bin/env bash
# Renderiza somente os dados variáveis do ConfigMap usando outputs Terraform já resolvidos.
# Não recebe nem imprime credenciais.
set -euo pipefail

for required in INFRA_HOST_POSTGRES POSTGRES_PORT POSTGRES_DB APP_PUBLIC_BASE_URL JWT_ISSUER \
    AWS_REGION AWS_ACCOUNT_ID ENVIRONMENT; do
    if [[ -z "${!required:-}" ]]; then
        echo "$required não foi resolvida para este ambiente." >&2
        exit 1
    fi
done

# Nomes definidos em terraform/main.tf. Sem estas chaves o OS sobe, mas não publica nem consome eventos.
TOPIC_ARN="arn:aws:sns:$AWS_REGION:$AWS_ACCOUNT_ID:oficina-os-events-$ENVIRONMENT.fifo"
QUEUE_URL="https://sqs.$AWS_REGION.amazonaws.com/$AWS_ACCOUNT_ID/os-events-$ENVIRONMENT.fifo"

# jq @json produz strings compatíveis com YAML quoted scalar e evita interpolação acidental.
quote() { jq -Rn --arg value "$1" '$value'; }
cat <<MANIFEST
apiVersion: v1
kind: ConfigMap
metadata:
  name: oficina-mecanica-config
data:
  INFRA_HOST_POSTGRES: $(quote "$INFRA_HOST_POSTGRES")
  POSTGRES_PORT: $(quote "$POSTGRES_PORT")
  POSTGRES_DB: $(quote "$POSTGRES_DB")
  APP_PUBLIC_BASE_URL: $(quote "$APP_PUBLIC_BASE_URL")
  JWT_ISSUER: $(quote "$JWT_ISSUER")
  JWT_EXPIRATION_HOURS: "8"
  APP_EVENTS_AWS_REGION: $(quote "$AWS_REGION")
  APP_EVENTS_SNS_TOPIC_ARN: $(quote "$TOPIC_ARN")
  APP_EVENTS_SQS_QUEUE_URL: $(quote "$QUEUE_URL")
MANIFEST

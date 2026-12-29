#!/bin/sh
set -eu

os_topic='arn:aws:sns:us-east-1:000000000000:os-events.fifo'
billing_topic='arn:aws:sns:us-east-1:000000000000:billing-events.fifo'
execution_topic=$(awslocal sns create-topic --name execution-events.fifo \
    --attributes FifoTopic=true,ContentBasedDeduplication=false --query TopicArn --output text)

execution_dlq=$(awslocal sqs create-queue --queue-name execution-events-dlq.fifo \
    --attributes FifoQueue=true --query QueueUrl --output text)
execution_dlq_arn=$(awslocal sqs get-queue-attributes --queue-url "$execution_dlq" \
    --attribute-names QueueArn --query Attributes.QueueArn --output text)
export execution_dlq_arn
execution_attributes=$(python3 -c \
    'import json,os; print(json.dumps({"FifoQueue":"true","RedrivePolicy":json.dumps({"deadLetterTargetArn":os.environ["execution_dlq_arn"],"maxReceiveCount":"5"})}))')
execution_queue=$(awslocal sqs create-queue --queue-name execution-events.fifo \
    --attributes "$execution_attributes" --query QueueUrl --output text)
execution_queue_arn=$(awslocal sqs get-queue-attributes --queue-url "$execution_queue" \
    --attribute-names QueueArn --query Attributes.QueueArn --output text)
os_queue=$(awslocal sqs get-queue-url --queue-name os-events.fifo --query QueueUrl --output text)
os_queue_arn=$(awslocal sqs get-queue-attributes --queue-url "$os_queue" \
    --attribute-names QueueArn --query Attributes.QueueArn --output text)
billing_queue=$(awslocal sqs get-queue-url --queue-name billing-events.fifo --query QueueUrl --output text)
billing_queue_arn=$(awslocal sqs get-queue-attributes --queue-url "$billing_queue" \
    --attribute-names QueueArn --query Attributes.QueueArn --output text)

os_policy=$(OS_QUEUE_ARN="$os_queue_arn" BILLING_TOPIC="$billing_topic" EXECUTION_TOPIC="$execution_topic" \
    python3 -c 'import json,os; q=os.environ["OS_QUEUE_ARN"]; print(json.dumps({"Policy":json.dumps({"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"Service":"sns.amazonaws.com"},"Action":"sqs:SendMessage","Resource":q,"Condition":{"ArnEquals":{"aws:SourceArn":t}}} for t in [os.environ["BILLING_TOPIC"],os.environ["EXECUTION_TOPIC"]]]})}))')
billing_policy=$(BILLING_QUEUE_ARN="$billing_queue_arn" OS_TOPIC="$os_topic" EXECUTION_TOPIC="$execution_topic" \
    python3 -c 'import json,os; q=os.environ["BILLING_QUEUE_ARN"]; print(json.dumps({"Policy":json.dumps({"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"Service":"sns.amazonaws.com"},"Action":"sqs:SendMessage","Resource":q,"Condition":{"ArnEquals":{"aws:SourceArn":t}}} for t in [os.environ["OS_TOPIC"],os.environ["EXECUTION_TOPIC"]]]})}))')
execution_policy=$(EXECUTION_QUEUE_ARN="$execution_queue_arn" OS_TOPIC="$os_topic" BILLING_TOPIC="$billing_topic" \
    python3 -c 'import json,os; q=os.environ["EXECUTION_QUEUE_ARN"]; print(json.dumps({"Policy":json.dumps({"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"Service":"sns.amazonaws.com"},"Action":"sqs:SendMessage","Resource":q,"Condition":{"ArnEquals":{"aws:SourceArn":t}}} for t in [os.environ["OS_TOPIC"],os.environ["BILLING_TOPIC"]]]})}))')
awslocal sqs set-queue-attributes --queue-url "$os_queue" --attributes "$os_policy"
awslocal sqs set-queue-attributes --queue-url "$billing_queue" --attributes "$billing_policy"
awslocal sqs set-queue-attributes --queue-url "$execution_queue" --attributes "$execution_policy"

awslocal sns subscribe --topic-arn "$os_topic" --protocol sqs --notification-endpoint "$execution_queue_arn" \
    --attributes '{"RawMessageDelivery":"true","FilterPolicy":"{\"type\":[\"work-order.estimate-submission-requested\"]}"}'
awslocal sns subscribe --topic-arn "$billing_topic" --protocol sqs --notification-endpoint "$execution_queue_arn" \
    --attributes '{"RawMessageDelivery":"true","FilterPolicy":"{\"type\":[\"part.created\",\"estimate.approved\",\"estimate.rejected\",\"estimate.expired\"]}"}'
os_billing_subscription=$(awslocal sns list-subscriptions-by-topic --topic-arn "$billing_topic" \
    --query "Subscriptions[?Endpoint=='$os_queue_arn'].SubscriptionArn | [0]" --output text)
if [ "$os_billing_subscription" = "None" ] || [ -z "$os_billing_subscription" ]; then
    awslocal sns subscribe --topic-arn "$billing_topic" --protocol sqs --notification-endpoint "$os_queue_arn" \
        --attributes '{"RawMessageDelivery":"true","FilterPolicy":"{\"type\":[\"estimate.created\",\"estimate.creation-failed\",\"estimate.cancelled\",\"estimate.sent-to-customer\",\"billing.charge-issued\",\"payment.confirmed\",\"payment.declined\"]}"}'
else
    awslocal sns set-subscription-attributes --subscription-arn "$os_billing_subscription" \
        --attribute-name FilterPolicy \
        --attribute-value '{"type":["estimate.created","estimate.creation-failed","estimate.cancelled","estimate.sent-to-customer","billing.charge-issued","payment.confirmed","payment.declined"]}'
fi
awslocal sns subscribe --topic-arn "$execution_topic" --protocol sqs --notification-endpoint "$os_queue_arn" \
    --attributes '{"RawMessageDelivery":"true","FilterPolicy":"{\"type\":[\"parts.reserved\",\"execution.enqueued\",\"parts.released\",\"execution.completed\",\"execution.failed\"]}"}'
awslocal sns subscribe --topic-arn "$execution_topic" --protocol sqs --notification-endpoint "$billing_queue_arn" \
    --attributes '{"RawMessageDelivery":"true","FilterPolicy":"{\"type\":[\"parts.reserved\",\"parts.reservation-failed\"]}"}'

payment_dlq=$(awslocal sqs create-queue --queue-name billing-payment-events-dlq.fifo \
    --attributes FifoQueue=true --query QueueUrl --output text)
payment_dlq_arn=$(awslocal sqs get-queue-attributes --queue-url "$payment_dlq" \
    --attribute-names QueueArn --query Attributes.QueueArn --output text)
payment_queue_arn='arn:aws:sqs:us-east-1:000000000000:billing-payment-events.fifo'
payment_attributes=$(DLQ_ARN="$payment_dlq_arn" QUEUE_ARN="$payment_queue_arn" TOPIC="$execution_topic" \
    python3 -c 'import json,os; e=os.environ; print(json.dumps({"FifoQueue":"true","RedrivePolicy":json.dumps({"deadLetterTargetArn":e["DLQ_ARN"],"maxReceiveCount":"5"}),"Policy":json.dumps({"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"Service":"sns.amazonaws.com"},"Action":"sqs:SendMessage","Resource":e["QUEUE_ARN"],"Condition":{"ArnEquals":{"aws:SourceArn":e["TOPIC"]}}}]})}))')
awslocal sqs create-queue --queue-name billing-payment-events.fifo --attributes "$payment_attributes"
awslocal sns subscribe --topic-arn "$execution_topic" --protocol sqs --notification-endpoint "$payment_queue_arn" \
    --attributes '{"RawMessageDelivery":"true","FilterPolicy":"{\"type\":[\"execution.completed\"]}"}'
touch /tmp/oficina-execution-events-ready

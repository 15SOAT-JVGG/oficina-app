#!/usr/bin/env python3
"""Teste ponta a ponta da Saga com OS, Billing e Execution reais sobre Docker Compose.

Cada cenário age só pelo que um usuário alcança: as APIs do gateway local e o link do e-mail de orçamento.
A infraestrutura é consultada apenas para conferir filtros e filas, nunca para publicar eventos.
"""
import argparse
import json
import os
import pathlib
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[2]
SOURCES = {
    "app": ROOT,
    "billing": pathlib.Path(os.environ.get("BILLING_SOURCE", ROOT.parent / "oficina-billing")),
    "execution": pathlib.Path(os.environ.get("EXECUTION_SOURCE", ROOT.parent / "oficina-execution")),
}
COMPOSE = ["docker", "compose", "-p", "oficina-e2e", "-f", str(ROOT / "docker-compose.yml"),
           "-f", str(ROOT / "infra/e2e/docker-compose.yml")]
API = f"http://127.0.0.1:{os.environ.get('E2E_PORT', '18080')}"
MAIL = f"http://127.0.0.1:{os.environ.get('E2E_MAIL_PORT', '18025')}"
LOGS = ROOT / "target/e2e"
QUEUES = ("os-events", "billing-events", "billing-payment-events", "execution-events")
STEP_TIMEOUT = 90
# Uma mensagem rejeitada só chega à DLQ depois de cinco tentativas.
DRAIN_TIMEOUT = 240


class E2EError(Exception):
    pass


def check(condition, message):
    if not condition:
        raise E2EError(message)


def wait(what, probe, timeout=STEP_TIMEOUT):
    deadline = time.monotonic() + timeout
    last = None
    while time.monotonic() < deadline:
        done, last = probe()
        if done:
            print(f"    ok: {what}", flush=True)
            return last
        time.sleep(1)
    raise E2EError(f"tempo esgotado ({timeout}s) esperando: {what}; último valor: {last}")


# ── Infraestrutura ───────────────────────────────────────────────────────────

def compose(*args, outcome="APPROVED", capture=False):
    result = subprocess.run([*COMPOSE, *args], env={**os.environ, "APP_PAYMENT_FAKE_OUTCOME": outcome},
                            stdout=subprocess.PIPE if capture else None, text=True, check=False)
    check(result.returncode == 0, f"falha em: docker compose {' '.join(args)}")
    return result.stdout


def aws(*args):
    output = compose("exec", "-T", "localstack", "awslocal", *args, "--output", "json", capture=True)
    return json.loads(output) if output.strip() else {}


def terraform_filters():
    """(tópico, fila) -> tipos assinados, lidos do Terraform dos três serviços."""
    subscription = re.compile(r"arn\s*=\s*var\.(\w+)_topic_arn\s*\n\s*filter\s*=\s*(\[[^\]]*\])")
    filters = {}
    for service, queue in (("app", "os-events"), ("billing", "billing-events"), ("execution", "execution-events")):
        text = (SOURCES[service] / "terraform/main.tf").read_text(encoding="utf-8")
        events, _, payments = text.partition("payment_subscriptions =")
        for target, block in ((queue, events), ("billing-payment-events", payments)):
            for topic, types in subscription.findall(block):
                filters[f"{topic}-events", target] = sorted(json.loads(types))
    check(len(filters) == 7, f"esperava 7 assinaturas no Terraform, encontrei {len(filters)}: {sorted(filters)}")
    return filters


def localstack_filters():
    filters = {}
    for subscription in aws("sns", "list-subscriptions")["Subscriptions"]:
        queue = subscription["Endpoint"].split(":")[-1].removesuffix(".fifo")
        if queue in QUEUES:
            attributes = aws("sns", "get-subscription-attributes", "--subscription-arn",
                             subscription["SubscriptionArn"])["Attributes"]
            topic = subscription["TopicArn"].split(":")[-1].removesuffix(".fifo")
            filters[topic, queue] = sorted(json.loads(attributes.get("FilterPolicy", "{}")).get("type", []))
    return filters


def check_filters():
    expected, actual = terraform_filters(), localstack_filters()
    different = [f"{key}: Terraform={expected.get(key)} LocalStack={actual.get(key)}"
                 for key in sorted(expected.keys() | actual.keys()) if expected.get(key) != actual.get(key)]
    check(not different, "filtros diferentes entre Terraform e LocalStack:\n  " + "\n  ".join(different))


def queue_depth(name):
    attributes = aws("sqs", "get-queue-attributes", "--queue-url",
                     f"http://localhost:4566/queue/us-east-1/000000000000/{name}.fifo", "--attribute-names",
                     "ApproximateNumberOfMessages", "ApproximateNumberOfMessagesNotVisible")["Attributes"]
    return sum(int(value) for value in attributes.values())


def check_queues():
    def drained():
        pending = {name: depth for name in QUEUES if (depth := queue_depth(name))}
        return not pending, pending
    wait("filas consumidas", drained, DRAIN_TIMEOUT)
    dead = {name: dead_types(name) for name in QUEUES if queue_depth(f"{name}-dlq")}
    check(not dead, f"mensagens em DLQ: {dead}")


def dead_types(name):
    """Tipos parados na DLQ, que é esvaziada para não reprovar também o cenário seguinte."""
    url = f"http://localhost:4566/queue/us-east-1/000000000000/{name}-dlq.fifo"
    messages = aws("sqs", "receive-message", "--queue-url", url, "--max-number-of-messages", "10").get("Messages", [])
    aws("sqs", "purge-queue", "--queue-url", url)
    return [found.group(1) if (found := re.search(r'type\W+([\w.-]+)', message["Body"])) else message["Body"][:80]
            for message in messages]


# ── APIs ─────────────────────────────────────────────────────────────────────

def request(method, url, body=None, token=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = None if body is None else json.dumps(body).encode()
    try:
        with urllib.request.urlopen(urllib.request.Request(url, data, headers, method=method), timeout=20) as reply:
            status, text = reply.status, reply.read().decode()
    except urllib.error.HTTPError as error:
        status, text = error.code, error.read().decode()
    except (urllib.error.URLError, ConnectionError, TimeoutError) as error:
        return 0, str(error)
    try:
        return status, json.loads(text)
    except ValueError:
        return status, text


class Workshop:
    """Oficina com cliente, veículo e serviço cadastrados; cada cenário usa uma peça própria."""

    def __init__(self):
        self.token = None
        self.customer = self.vehicle = self.service = None

    def call(self, method, path, body=None, expected=(200, 201, 202, 204)):
        status, reply = request(method, API + path, body, self.token)
        check(status in expected, f"{method} {path} respondeu {status}: {reply}")
        return reply

    def wait_ready(self):
        def ready():
            status, reply = request("POST", API + "/v1/auth/login", {"username": "admin", "password": "admin123"})
            if status != 200:
                return False, f"login: {status}"
            self.token = reply["token"]
            states = {path: request("GET", API + path, token=self.token)[0]
                      for path in ("/admin/services", "/v1/execution/queue")}
            return all(status == 200 for status in states.values()), states
        wait("serviços prontos", ready, 180)

    def create(self, path, body, key, id_field):
        self.call("POST", path, body)
        listed = self.call("GET", path + "?size=100")
        found = [item for item in (listed["content"] if isinstance(listed, dict) else listed) if item[key] == body[key]]
        check(len(found) == 1, f"{path} não listou o cadastro com {key}={body[key]}")
        return found[0][id_field]

    def seed(self):
        self.customer = self.create("/v1/customer", {
            "firstName": "Maria", "lastName": "Teste", "email": "maria@example.com", "phoneNumber": "11999990000",
            "document": "52998224725"}, "document", "customerId")
        self.vehicle = self.create("/v1/vehicle", {
            "customerId": self.customer, "licensePlate": "ABC1D23", "manufacturer": "Fiat", "model": "Argo",
            "color": "Branco", "year": 2022, "kmDriven": 35000, "type": "CAR"}, "licensePlate", "id")
        self.service = self.create("/admin/services", {
            "name": "Troca de óleo", "description": "Troca completa", "basePrice": 100,
            "estimatedDurationMinutes": 30, "active": True}, "name", "id")

    def part(self, name, stock):
        part = self.create("/admin/parts", {
            "name": name, "description": "Peça de teste", "unitPrice": 20, "unit": "UN", "partType": "PART"},
            "name", "id")
        if stock:
            self.call("PATCH", f"/admin/parts/{part}/stock?adjustment={stock}")
        return part

    def stock(self, part):
        return self.call("GET", f"/admin/parts/{part}/stock")["balance"]


class Order:
    def __init__(self, workshop, part, quantity=2):
        self.workshop = workshop
        request("DELETE", MAIL + "/api/v1/messages")
        self.id = workshop.call("POST", "/v1/work-orders", {
            "customerId": workshop.customer, "vehicleId": workshop.vehicle, "description": "Revisão",
            "priority": "MEDIUM", "services": [{"serviceItemId": workshop.service}],
            "parts": [{"partId": part, "quantity": quantity}]})["workOrder"]["workOrderId"]
        self.expect(estimateProgress="CRIADO")
        self.move("DIAGNOSIS")
        workshop.call("POST", f"/v1/work-orders/{self.id}/estimate", {}, expected=(202,))

    def view(self):
        return self.workshop.call("GET", f"/v1/work-orders/{self.id}")

    def expect(self, **fields):
        def matches():
            current = self.view()
            seen = {name: current.get(name) for name in fields}
            return seen == fields, seen
        wait(f"OS com {fields}", matches)

    def move(self, status, expected=(200,)):
        return self.workshop.call("PATCH", f"/v1/work-orders/{self.id}/status", {"status": status}, expected)

    def decide(self, action):
        """Usa o link do e-mail, como o cliente."""
        def link():
            for message in request("GET", MAIL + "/api/v1/messages")[1].get("messages", []):
                text = request("GET", f"{MAIL}/api/v1/message/{message['ID']}")[1]["Text"]
                if found := re.search(rf"/v1/public/work-orders/estimate-decisions/v1\.[0-9a-f-]+\.{action}\.\S+", text):
                    return True, found.group()
            return False, "nenhum e-mail de orçamento"
        self.workshop.token, token = None, self.workshop.token
        try:
            self.workshop.call("POST", wait("e-mail do orçamento", link), expected=(204,))
        finally:
            self.workshop.token = token

    def finish_with_payment(self, payment):
        self.expect(status="WAITING_APPROVAL")
        self.decide("APPROVE")
        self.expect(status="IN_PROGRESS")
        self.workshop.call("PATCH", f"/v1/work-orders/{self.id}/close", {"finalValue": 140})
        self.expect(status="COMPLETED", paymentStatus=payment)


# ── Cenários ─────────────────────────────────────────────────────────────────

def approved_payment(workshop):
    part = workshop.part("Filtro de óleo", stock=10)
    order = Order(workshop, part)
    order.finish_with_payment("CONFIRMED")
    order.move("DELIVERED")
    order.expect(status="DELIVERED")
    check(workshop.stock(part) == 8, "as peças usadas deveriam sair do estoque")


def missing_part(workshop):
    order = Order(workshop, workshop.part("Pastilha de freio", stock=1))
    order.expect(status="DIAGNOSIS", estimateFailureReason="One or more parts have insufficient stock")


def rejected_estimate(workshop):
    part = workshop.part("Correia dentada", stock=10)
    order = Order(workshop, part)
    order.expect(status="WAITING_APPROVAL")
    check(workshop.stock(part) == 8, "o envio do orçamento deveria reservar as peças")
    order.decide("REJECT")
    order.expect(status="COMPLETED", cancellationReason="recusa")
    check(workshop.stock(part) == 10, "a recusa deveria devolver as peças ao estoque")


def service_down(workshop):
    part = workshop.part("Bateria", stock=10)
    compose("stop", "execution")
    try:
        order = Order(workshop, part)
        wait("pedido de reserva parado na fila", lambda: (bool(depth := queue_depth("execution-events")), depth))
        order.expect(status="DIAGNOSIS")
    finally:
        compose("start", "execution")
        compose("restart", "gateway")
    workshop.wait_ready()
    order.finish_with_payment("CONFIRMED")
    check(workshop.stock(part) == 8, "a retomada deveria reservar as peças uma única vez")


def declined_payment(workshop):
    compose("up", "-d", "--no-build", "--force-recreate", "--no-deps", "billing", outcome="DECLINED")
    # O nginx resolve o endereço do Billing só ao iniciar.
    compose("restart", "gateway", outcome="DECLINED")
    workshop.wait_ready()
    order = Order(workshop, workshop.part("Vela de ignição", stock=10))
    order.finish_with_payment("DECLINED")
    reply = order.move("DELIVERED", expected=(422,))
    check(reply["code"] == "PAYMENT_NOT_CONFIRMED", f"erro inesperado na entrega: {reply}")
    order.expect(status="COMPLETED", paymentStatus="DECLINED")


SCENARIOS = (
    ("Aprovação, execução, pagamento e entrega", approved_payment),
    ("Falta de peça mantém a OS em diagnóstico", missing_part),
    ("Recusa do cliente libera a reserva e cancela a OS", rejected_estimate),
    ("Execution fora do ar no meio da Saga e retomada", service_down),
    ("Pagamento recusado bloqueia a entrega", declined_payment),
)


def publish(results):
    lines = ["| Etapa | Resultado | Tempo |", "|---|---|---|"]
    lines += [f"| {name} | {'passou' if error is None else 'falhou: ' + error.splitlines()[0]} | {seconds:.0f}s |"
              for name, error, seconds in results]
    print("\n" + "\n".join(lines), flush=True)
    if summary := os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(summary, "a", encoding="utf-8") as file:
            file.write("## Saga ponta a ponta\n\n" + "\n".join(lines) + "\n")


def save_logs():
    LOGS.mkdir(parents=True, exist_ok=True)
    for service in ("app", "billing", "execution", "gateway", "localstack"):
        with open(LOGS / f"{service}.log", "w", encoding="utf-8") as file:
            subprocess.run([*COMPOSE, "logs", "--no-color", service], stdout=file, stderr=subprocess.STDOUT, check=False)
    print(f"logs em {LOGS}")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--no-build", action="store_true", help="reaproveita as imagens já construídas")
    parser.add_argument("--keep", action="store_true", help="mantém o ambiente no ar ao terminar")
    options = parser.parse_args()
    results, workshop = [], Workshop()

    def step(name, action):
        print(f"\n== {name}", flush=True)
        started = time.monotonic()
        try:
            action()
            error = None
        except Exception as failure:  # noqa: BLE001 - qualquer falha precisa aparecer no resumo
            error = str(failure) if isinstance(failure, E2EError) else repr(failure)
            print(f"    FALHOU: {error}", flush=True)
        results.append((name, error, time.monotonic() - started))
        return error is None

    def start():
        compose("down", "-v", "--remove-orphans")
        compose("up", "-d", "--wait", "localstack")
        check_filters()
        if not options.no_build:
            compose("build")
        compose("up", "-d", "--no-build")
        workshop.wait_ready()
        workshop.seed()

    def run(scenario):
        scenario(workshop)
        check_queues()

    try:
        if step("Filtros iguais ao Terraform e ambiente no ar", start):
            for name, scenario in SCENARIOS:
                step(name, lambda scenario=scenario: run(scenario))
        failed = any(error for _, error, _ in results)
        if failed:
            save_logs()
    finally:
        if not options.keep:
            subprocess.run([*COMPOSE, "down", "-v", "--remove-orphans"], check=False)
    publish(results)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

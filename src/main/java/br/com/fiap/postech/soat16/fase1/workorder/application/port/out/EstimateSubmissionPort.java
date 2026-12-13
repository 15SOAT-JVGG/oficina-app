package br.com.fiap.postech.soat16.fase1.workorder.application.port.out;

import java.util.UUID;

import io.smallrye.mutiny.Uni;

/** Grava a solicitação de reserva e a projeção na transação corrente. */
@FunctionalInterface
public interface EstimateSubmissionPort {
    enum Outcome { SUBMITTED, ALREADY_SUBMITTED, NOT_READY }

    Uni<Outcome> submit(UUID workOrderId);
}

package br.com.fiap.postech.soat16.fase1.workorder.domain.exception;

import static br.com.fiap.postech.soat16.fase1.shared.domain.exception.ErrorType.BUSINESS;
import static br.com.fiap.postech.soat16.fase1.workorder.domain.exception.WorkOrderErrorCode.PAYMENT_NOT_CONFIRMED;

import br.com.fiap.postech.soat16.fase1.shared.domain.exception.AppException;

public class PaymentNotConfirmedException extends AppException {

    public PaymentNotConfirmedException() {
        super("Payment must be confirmed before the work order can be delivered", PAYMENT_NOT_CONFIRMED, BUSINESS);
    }
}

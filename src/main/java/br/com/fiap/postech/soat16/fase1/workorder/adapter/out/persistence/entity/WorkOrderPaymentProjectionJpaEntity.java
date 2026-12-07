package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.persistence.entity;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.PaymentStatus;

import lombok.Getter;
import lombok.Setter;

@Entity(name = "WorkOrderPaymentProjection")
@Table(name = "work_order_payment_projection", schema = "oficina_mecanica")
@Getter
@Setter
public class WorkOrderPaymentProjectionJpaEntity {

    @Id
    @Column(name = "work_order_id", nullable = false)
    private UUID workOrderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false, length = 20)
    private PaymentStatus paymentStatus;

    @Column(name = "charge_id", unique = true)
    private UUID chargeId;

    @Column(name = "charge_issued_event_id")
    private UUID chargeIssuedEventId;

    @Column(name = "charge_amount", precision = 10, scale = 2)
    private BigDecimal chargeAmount;

    @Column(name = "charge_currency", length = 3)
    private String chargeCurrency;
}

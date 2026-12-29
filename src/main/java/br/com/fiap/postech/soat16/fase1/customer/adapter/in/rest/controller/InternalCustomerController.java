package br.com.fiap.postech.soat16.fase1.customer.adapter.in.rest.controller;

import jakarta.annotation.security.RolesAllowed;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.validation.Valid;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import org.eclipse.microprofile.openapi.annotations.Operation;

import br.com.fiap.postech.soat16.fase1.customer.adapter.in.rest.dto.request.CustomerLookupRequestDto;
import br.com.fiap.postech.soat16.fase1.customer.adapter.in.rest.dto.response.CustomerLookupResponseDto;
import br.com.fiap.postech.soat16.fase1.customer.application.CustomerService;
import br.com.fiap.postech.soat16.fase1.customer.domain.exception.CustomerNotFoundException;

import io.smallrye.mutiny.Uni;
import lombok.RequiredArgsConstructor;

/**
 * Contrato privado da Lambda de autenticação. O papel só existe no token que ela assina para si mesma, e o
 * Authorizer do gateway recusa esse papel: a rota não é alcançável de fora da VPC.
 */
@ApplicationScoped
@RequiredArgsConstructor
@Path("/internal/customers")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed(InternalCustomerController.AUTH_LAMBDA_ROLE)
public class InternalCustomerController {

    static final String AUTH_LAMBDA_ROLE = "AUTH_LAMBDA";

    private final CustomerService service;

    /** POST, e não GET, para o CPF não aparecer em URL, log de acesso ou trace. */
    @POST
    @Path("/lookup")
    @Operation(hidden = true)
    public Uni<CustomerLookupResponseDto> lookup(@Valid CustomerLookupRequestDto request) {
        return service.findByDocument(request.document())
                .map(customer -> new CustomerLookupResponseDto(customer.customerId(), customer.active()))
                .onFailure(CustomerNotFoundException.class).transform(ignored -> new CustomerNotFoundException());
    }
}

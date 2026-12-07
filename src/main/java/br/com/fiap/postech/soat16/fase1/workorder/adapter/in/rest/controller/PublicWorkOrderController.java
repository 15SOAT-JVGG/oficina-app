package br.com.fiap.postech.soat16.fase1.workorder.adapter.in.rest.controller;

import jakarta.annotation.security.PermitAll;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import br.com.fiap.postech.soat16.fase1.workorder.adapter.in.rest.WorkOrderRestMapper;
import br.com.fiap.postech.soat16.fase1.workorder.adapter.in.rest.dto.response.WorkOrderTrackingResponseDto;
import br.com.fiap.postech.soat16.fase1.workorder.adapter.in.rest.openapi.PublicWorkOrderControllerDocs;
import br.com.fiap.postech.soat16.fase1.workorder.application.WorkOrderService;

import io.smallrye.mutiny.Uni;
import lombok.RequiredArgsConstructor;

@ApplicationScoped
@RequiredArgsConstructor
@Path("/v1/public/work-orders")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@PermitAll
public class PublicWorkOrderController implements PublicWorkOrderControllerDocs {

    private final WorkOrderService service;

    /**
     * O link de acompanhamento é a única credencial do cliente: não existe rota por id, porque ela
     * entregaria o andamento a quem apenas conhecesse o identificador da ordem.
     */
    @GET
    @Path("/tracking/{token}")
    @Override
    public Uni<WorkOrderTrackingResponseDto> track(@PathParam("token") String token) {
        return service.track(token).map(WorkOrderRestMapper::toResponse);
    }
}

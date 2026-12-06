package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

import org.eclipse.microprofile.jwt.JsonWebToken;
import org.junit.jupiter.api.Test;

import br.com.fiap.postech.soat16.fase1.workorder.domain.exception.InvalidWorkOrderTrackingTokenException;

import io.smallrye.jwt.auth.principal.JWTParser;

class JwtWorkOrderTrackingTokenAdapterTest {
    private final JWTParser parser = mock(JWTParser.class);
    private final JwtWorkOrderTrackingTokenAdapter adapter = new JwtWorkOrderTrackingTokenAdapter("oficina-api", parser);

    @Test
    void readsOrderAndIssueTimeFromSignedTrackingPurpose() throws Exception {
        UUID orderId = UUID.randomUUID();
        LocalDateTime issuedAt = LocalDateTime.of(2026, 12, 1, 12, 30);
        JsonWebToken jwt = mock(JsonWebToken.class);
        when(parser.parse("valid")).thenReturn(jwt);
        when(jwt.getClaim("purpose")).thenReturn("work-order-tracking");
        when(jwt.getSubject()).thenReturn(orderId.toString());
        when(jwt.getIssuedAtTime()).thenReturn(issuedAt.atZone(ZoneId.systemDefault()).toEpochSecond());

        var token = adapter.read("valid");

        assertEquals(orderId, token.workOrderId());
        assertEquals(issuedAt, token.issuedAt());
        assertEquals(issuedAt.plusDays(30), token.expiresAt());
    }

    @Test
    void rejectsWrongPurposeMissingSubjectAndMissingIssuedAt() throws Exception {
        JsonWebToken wrongPurpose = mock(JsonWebToken.class);
        when(parser.parse("wrong-purpose")).thenReturn(wrongPurpose);
        when(wrongPurpose.getClaim("purpose")).thenReturn("login");
        assertThrows(InvalidWorkOrderTrackingTokenException.class, () -> adapter.read("wrong-purpose"));

        JsonWebToken missingSubject = trackingJwt(null, 1);
        when(parser.parse("missing-subject")).thenReturn(missingSubject);
        assertThrows(InvalidWorkOrderTrackingTokenException.class, () -> adapter.read("missing-subject"));

        JsonWebToken missingIssuedAt = trackingJwt(UUID.randomUUID().toString(), 0);
        when(parser.parse("missing-issued-at")).thenReturn(missingIssuedAt);
        assertThrows(InvalidWorkOrderTrackingTokenException.class, () -> adapter.read("missing-issued-at"));
    }

    @Test
    void rejectsMalformedSubjectAndParserFailure() throws Exception {
        JsonWebToken malformedSubject = trackingJwt("not-a-uuid", 1);
        when(parser.parse("malformed-subject")).thenReturn(malformedSubject);
        assertThrows(InvalidWorkOrderTrackingTokenException.class, () -> adapter.read("malformed-subject"));

        when(parser.parse("malformed-token")).thenThrow(new io.smallrye.jwt.auth.principal.ParseException("bad token"));
        assertThrows(InvalidWorkOrderTrackingTokenException.class, () -> adapter.read("malformed-token"));
    }

    private JsonWebToken trackingJwt(String subject, long issuedAt) {
        JsonWebToken jwt = mock(JsonWebToken.class);
        when(jwt.getClaim("purpose")).thenReturn("work-order-tracking");
        when(jwt.getSubject()).thenReturn(subject);
        when(jwt.getIssuedAtTime()).thenReturn(issuedAt);
        return jwt;
    }
}

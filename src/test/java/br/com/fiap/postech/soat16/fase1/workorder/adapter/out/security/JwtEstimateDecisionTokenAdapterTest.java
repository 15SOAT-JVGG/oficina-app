package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.eclipse.microprofile.jwt.JsonWebToken;
import org.junit.jupiter.api.Test;

import br.com.fiap.postech.soat16.fase1.workorder.domain.exception.InvalidEstimateDecisionTokenException;

import io.smallrye.jwt.auth.principal.JWTParser;

class JwtEstimateDecisionTokenAdapterTest {
    private final JWTParser parser = mock(JWTParser.class);
    private final JwtEstimateDecisionTokenAdapter adapter = new JwtEstimateDecisionTokenAdapter("oficina-api", parser);

    @Test
    void readsOnlyEstimateDecisionTokenIdentifiers() throws Exception {
        UUID tokenId = UUID.randomUUID();
        JsonWebToken jwt = mock(JsonWebToken.class);
        when(parser.parse("valid")).thenReturn(jwt);
        when(jwt.getClaim("purpose")).thenReturn("estimate-decision");
        when(jwt.getSubject()).thenReturn(tokenId.toString());

        assertEquals(tokenId, adapter.readTokenId("valid"));
    }

    @Test
    void rejectsOtherPurposesMalformedIdentifiersAndParserErrors() throws Exception {
        JsonWebToken otherPurpose = mock(JsonWebToken.class);
        when(parser.parse("other-purpose")).thenReturn(otherPurpose);
        when(otherPurpose.getClaim("purpose")).thenReturn("login");
        assertThrows(InvalidEstimateDecisionTokenException.class, () -> adapter.readTokenId("other-purpose"));

        JsonWebToken malformedSubject = mock(JsonWebToken.class);
        when(parser.parse("bad-subject")).thenReturn(malformedSubject);
        when(malformedSubject.getClaim("purpose")).thenReturn("estimate-decision");
        when(malformedSubject.getSubject()).thenReturn("invalid-id");
        assertThrows(InvalidEstimateDecisionTokenException.class, () -> adapter.readTokenId("bad-subject"));

        when(parser.parse("malformed-token")).thenThrow(new io.smallrye.jwt.auth.principal.ParseException("bad token"));
        assertThrows(InvalidEstimateDecisionTokenException.class, () -> adapter.readTokenId("malformed-token"));
    }
}

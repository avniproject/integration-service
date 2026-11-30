package org.avni_integration_service.avni.client;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

// #135: avni-server answers an expired login with a bare 401, which named no cause, so the client never signed in again.
@SuppressWarnings("unchecked")
public class AvniHttpClientReloginTest {
    private final RestTemplate restTemplate = mock(RestTemplate.class);
    private final AvniHttpClient avniHttpClient = new AvniHttpClient();
    private final AvniSession session = spy(new AvniSession("http://localhost:8021", "integration@tanuh_uat_local", "any", false));

    @BeforeEach
    public void setUp() {
        ReflectionTestUtils.setField(avniHttpClient, "restTemplate", restTemplate);
        avniHttpClient.setAvniSession(session);
    }

    @AfterEach
    public void tearDown() {
        AvniHttpClient.removeAvniSession();
    }

    private static HttpClientErrorException unauthorized() {
        return HttpClientErrorException.create(HttpStatus.UNAUTHORIZED, "Unauthorized", HttpHeaders.EMPTY, new byte[0], null);
    }

    private void avniAnswers(Object first, Object... rest) {
        var stubbing = when(restTemplate.exchange(any(URI.class), any(HttpMethod.class), any(HttpEntity.class), eq(String.class)));
        stubbing = first instanceof RuntimeException e ? stubbing.thenThrow(e) : stubbing.thenReturn((ResponseEntity<String>) first);
        for (Object next : rest)
            stubbing = next instanceof RuntimeException e ? stubbing.thenThrow(e) : stubbing.thenReturn((ResponseEntity<String>) next);
    }

    @Test
    public void aBare401SignsInAgainAndRepeatsTheCallOnce() {
        avniAnswers(unauthorized(), ResponseEntity.ok("{}"));

        ResponseEntity<String> response = avniHttpClient.get("/api/encounter/abc", String.class);

        assertEquals("{}", response.getBody());
        verify(session).clearAuthInformation();
        verify(restTemplate, times(2)).exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class));
    }

    @Test
    public void aWriteIsRepeatedWithItsBodyAfterSigningInAgain() {
        avniAnswers(unauthorized(), ResponseEntity.ok("{}"));

        avniHttpClient.patch("/api/encounter/abc", Map.of("observations", Map.of("QC status", "QC Pass")), String.class);

        verify(session).clearAuthInformation();
        verify(restTemplate, times(2)).exchange(any(URI.class), eq(HttpMethod.PATCH),
                argThat((HttpEntity<?> entity) -> String.valueOf(entity.getBody()).contains("QC Pass")), eq(String.class));
    }

    @Test
    public void a401AfterSigningInAgainIsThrownAsARefusedLoginWithoutAThirdCall() {
        avniAnswers(unauthorized(), unauthorized());

        AvniLoginRefusedException e = assertThrows(AvniLoginRefusedException.class, () -> avniHttpClient.get("/api/encounter/abc", String.class));

        assertTrue(e.getCause() instanceof HttpClientErrorException.Unauthorized);
        verify(restTemplate, times(2)).exchange(any(URI.class), any(HttpMethod.class), any(HttpEntity.class), eq(String.class));
    }

    // A changed password: the sign-in itself fails, so the call is not repeated and the job is told to stop.
    @Test
    public void aSignInThatFailsIsThrownAsARefusedLoginWithoutRepeatingTheCall() {
        AvniHttpClient client = spy(avniHttpClient);
        doReturn(true).when(session).getAuthWithAvni();
        doReturn("expired-token").doThrow(new RuntimeException("NotAuthorizedException: Incorrect username or password"))
                .when(client).fetchAuthToken();
        avniAnswers(unauthorized());

        AvniLoginRefusedException e = assertThrows(AvniLoginRefusedException.class, () -> client.get("/api/encounter/abc", String.class));

        assertTrue(e.getCause().getMessage().contains("Incorrect username or password"));
        verify(restTemplate, times(1)).exchange(any(URI.class), any(HttpMethod.class), any(HttpEntity.class), eq(String.class));
    }

    @Test
    public void anyOtherRefusalIsThrownAsItIsWithoutSigningInAgain() {
        avniAnswers(HttpClientErrorException.create(HttpStatus.FORBIDDEN, "Forbidden", HttpHeaders.EMPTY, new byte[0], null));

        assertThrows(HttpClientErrorException.Forbidden.class, () -> avniHttpClient.get("/api/encounter/abc", String.class));

        verify(session, never()).clearAuthInformation();
        verify(restTemplate, times(1)).exchange(any(URI.class), any(HttpMethod.class), any(HttpEntity.class), eq(String.class));
    }
}

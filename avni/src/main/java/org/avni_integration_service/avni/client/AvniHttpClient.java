package org.avni_integration_service.avni.client;

import org.apache.log4j.Logger;
import org.avni_integration_service.avni.domain.auth.IdpDetailsResponse;
import org.avni_integration_service.util.ObjectJsonMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.File;
import java.net.URI;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;

@Component
public class AvniHttpClient {
    @Autowired
    @Qualifier("AvniRestTemplate")
    private RestTemplate restTemplate;

    private static final Logger logger = Logger.getLogger(AvniHttpClient.class);

    private static ThreadLocal<AvniSession> avniSessions = new ThreadLocal<>();

    public void setAvniSession(AvniSession avniSession) {
        avniSessions.set(avniSession);
    }

    public static void removeAvniSession() {
        avniSessions.remove();
    }

    AvniSession getAvniSession() {
        AvniSession avniSession = avniSessions.get();
        if (avniSession == null)
            throw new IllegalStateException("No Avni connection available. Have you called setAvniConnectionDetails.");
        return avniSession;
    }

    public <T> ResponseEntity<T> get(String path, Map<String, String> queryParams, Class<T> returnType) {
        UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(getAvniSession().apiUrl(path));
        for (var entry : queryParams.entrySet()) {
            builder.queryParam(entry.getKey(), entry.getValue());
        }

        URI uri = builder.build().toUri();
        return getResponseEntity(returnType, uri, HttpMethod.GET, null);
    }

    private <T> ResponseEntity<T> getResponseEntity(Class<T> returnType, URI uri, HttpMethod method, String json) {
        try {
            logger.debug("%s %s".formatted(method.name(), uri.toString()));
            return restTemplate.exchange(uri, method, getRequestEntity(json), returnType);
        } catch (HttpClientErrorException.Unauthorized e) {
            // Avni answers an expired login with a 401 that does not name the cause, so any 401 signs in again
            logger.warn(String.format("Avni refused the login for %s %s, signing in again", method.name(), uri));
            return exchangeAfterSigningInAgain(returnType, uri, method, json);
        } catch (HttpServerErrorException.InternalServerError e) {
            if (e.getMessage().contains("TokenExpiredException"))
                return exchangeAfterSigningInAgain(returnType, uri, method, json);
            logger.error(String.format("URI: %s, Errored Request body: %s", uri, json));
            throw e;
        } catch (Exception e) {
            logger.error(String.format("URI: %s, Errored Request body: %s", uri, json));
            throw e;
        }
    }

    // Tried once more only. A sign-in that fails, or a 401 to a fresh login, is not a stale token, so it is thrown for
    // the job to stop its run on: every later call would sign in again and fail the same way.
    private <T> ResponseEntity<T> exchangeAfterSigningInAgain(Class<T> returnType, URI uri, HttpMethod method, String json) {
        getAvniSession().clearAuthInformation();
        HttpEntity<String> requestEntity;
        try {
            requestEntity = getRequestEntity(json);
        } catch (RuntimeException e) {
            throw new AvniLoginRefusedException(String.format("Signing in again failed for %s %s", method.name(), uri), e);
        }
        try {
            return restTemplate.exchange(uri, method, requestEntity, returnType);
        } catch (HttpClientErrorException.Unauthorized e) {
            logger.error(String.format("URI: %s, Errored Request body: %s", uri, json));
            throw new AvniLoginRefusedException(String.format("Avni refused %s %s after signing in again", method.name(), uri), e);
        } catch (Exception e) {
            logger.error(String.format("URI: %s, Errored Request body: %s", uri, json));
            throw e;
        }
    }

    private HttpEntity<String> getRequestEntity(String json) {
        return json == null ? new HttpEntity<>(authHeaders()) : new HttpEntity<>(json, authHeaders());
    }

    public <T> ResponseEntity<T> get(String url, Class<T> returnType) {
        return get(url, new HashMap<>(), returnType);
    }

    public <T, U> ResponseEntity<U> post(String url, T requestBody, Class<U> returnType) {
        logger.info(String.format("POST: %s", url));
        UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(getAvniSession().apiUrl(url));
        String json = ObjectJsonMapper.writeValueAsString(requestBody);
        return getResponseEntity(returnType, builder.build().toUri(), HttpMethod.POST, json);
    }

    public <T, U> ResponseEntity<U> put(String url, T requestBody, Class<U> returnType) {
        logger.info(String.format("PUT: %s", url));
        UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(getAvniSession().apiUrl(url));
        String json = ObjectJsonMapper.writeValueAsString(requestBody);
        return getResponseEntity(returnType, builder.build().toUri(), HttpMethod.PUT, json);
    }

    public <T, U> ResponseEntity<U> patch(String url, T requestBody, Class<U> returnType) {
        logger.info(String.format("PATCH: %s", url));
        UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(getAvniSession().apiUrl(url));
        String json = ObjectJsonMapper.writeValueAsString(requestBody);
        return getResponseEntity(returnType, builder.build().toUri(), HttpMethod.PATCH, json);
    }

    public ResponseEntity<String> putMedia(String url,String foldername,String filename,MediaType contentType){
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(contentType);
            File file = new File(foldername,filename);
            URL requestUrl = new URL(url);
            UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(url);
            FileSystemResource fileResource = new FileSystemResource(file);
            HttpEntity<FileSystemResource> requestEntity = new HttpEntity<>(fileResource, headers);
            logger.info(String.format("PUT for upload %s to %s",file.getAbsoluteFile(), builder.build().toUri()));
            return restTemplate.exchange(requestUrl.toURI(), HttpMethod.PUT, requestEntity, String.class);
        }
        catch (Exception e) {
            logger.error(String.format("URI: %s, Errored Filepath: %s",url,filename),e);
            return ResponseEntity.status(HttpStatus.EXPECTATION_FAILED).body(e.getMessage());
        }
    }
    public <T> ResponseEntity<T> delete(String url,  Map<String, String> queryParams, String json, Class<T> returnType) {
        logger.info(String.format("DELETE: %s", url));
        UriComponentsBuilder builder = UriComponentsBuilder.fromHttpUrl(getAvniSession().apiUrl(url));
        for (var entry : queryParams.entrySet()) {
            builder.queryParam(entry.getKey(), entry.getValue());
        }
        return getResponseEntity(returnType, builder.build().toUri(), HttpMethod.DELETE, json);
    }

    private HttpHeaders authHeaders() {
        HttpHeaders headers = new HttpHeaders();
        if (!getAvniSession().getAuthWithAvni()) { //Skip Cognito Auth Token fetch in local
            headers.add("user-name", getAvniSession().getAvniImplUser());
        } else {
            headers.add("auth-token", fetchAuthToken());
        }
        headers.add("content-type", "application/json");
        return headers;
    }

    // The session's ID token for the service's own use against another system that accepts Avni's Cognito tokens.
    // Signs in when the session holds none. Null when the session does not sign in to Avni (avni_auth_enabled false).
    public String getIdToken() {
        if (!getAvniSession().getAuthWithAvni()) return null;
        return fetchAuthToken();
    }

    // Signs in again and returns the new token, for a caller whose request was refused with an expired one.
    public String renewIdToken() {
        getAvniSession().clearAuthInformation();
        return getIdToken();
    }

    String fetchAuthToken() {
        String idToken = getAvniSession().getIdToken();
        if (idToken != null) return idToken;

        RestTemplate restTemplate = new RestTemplate();
        logger.debug("Getting cognito details");
        ResponseEntity<IdpDetailsResponse> response = restTemplate.getForEntity(getAvniSession().apiUrl("/idp-details"), IdpDetailsResponse.class);
        IdpDetailsResponse idpDetailsResponse = response.getBody();
        return getAvniSession().fetchIdToken(idpDetailsResponse);
    }

    public String getUri(String url, HashMap<String, String> queryParams) {
        return getAvniSession().getUri(url, queryParams);
    }
}

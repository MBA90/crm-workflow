package com.crm.workflow.config;

import feign.RequestInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;

/**
 * Feign configuration for service-to-service calls secured by client_credentials. Attaches
 * a bearer token fetched/cached via OAuth2ClientCredentialsConfig's manager, using the Feign
 * client's own name (@FeignClient(name = ...)) as the OAuth2 client registration id - so any
 * Feign client can reuse this by pointing configuration = OAuth2FeignClientConfig.class,
 * provided its name matches a spring.security.oauth2.client.registration entry.
 *
 * Deliberately not annotated with @Configuration and not otherwise a Spring stereotype -
 * Spring Cloud OpenFeign instantiates it in each client's own isolated context via
 * @FeignClient(configuration = ...), and annotating it would make it component-scanned as a
 * global bean shared by every Feign client.
 */
public class OAuth2FeignClientConfig {

    @Bean
    public RequestInterceptor oauth2BearerTokenInterceptor(OAuth2AuthorizedClientManager oauth2AuthorizedClientManager) {
        return requestTemplate -> {
            String registrationId = requestTemplate.feignTarget().name();
            OAuth2AuthorizeRequest authorizeRequest = OAuth2AuthorizeRequest
                    .withClientRegistrationId(registrationId)
                    .principal(registrationId)
                    .build();

            OAuth2AuthorizedClient authorizedClient = oauth2AuthorizedClientManager.authorize(authorizeRequest);
            if (authorizedClient != null) {
                requestTemplate.header(HttpHeaders.AUTHORIZATION, "Bearer " + authorizedClient.getAccessToken().getTokenValue());
            }
        };
    }
}

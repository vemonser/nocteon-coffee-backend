package com.nocteon.nocteon_api.mail.dataProvider;

import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

/**
 * Builds the storefront links that transactional order e-mails carry.
 *
 * <p>The storefront serves every locale under a prefix ({@code /en/...} or
 * {@code /ar/...}), so a bare {@code /account/orders/{id}} would be redirected
 * to the wrong page. The e-mail's own locale decides the prefix.
 */
@Component
public class OrderEmailLinks {

    private final String frontendUrl;

    public OrderEmailLinks(@Value("${application.frontend-url:http://localhost:4200}") String frontendUrl) {
        this.frontendUrl = frontendUrl;
    }

    public String orderUrl(Long orderId) {
        return frontendUrl + "/" + localePrefix() + "/account/orders/" + orderId;
    }

    public String retryUrl(Long orderId) {
        return orderUrl(orderId) + "?retry=1";
    }

    private String localePrefix() {
        String language = LocaleContextHolder.getLocale().getLanguage().toLowerCase(Locale.ROOT);
        return "ar".equals(language) ? "ar" : "en";
    }
}

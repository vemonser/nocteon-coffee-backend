package com.nocteon.nocteon_api.mail.dataProvider;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;

class OrderEmailLinksTest {

    private final OrderEmailLinks links = new OrderEmailLinks("https://shop.test");

    @AfterEach
    void resetLocale() {
        LocaleContextHolder.resetLocaleContext();
    }

    @Test
    void buildsLocalePrefixedOrderAndRetryLinks() {
        LocaleContextHolder.setLocale(Locale.forLanguageTag("ar-EG"));
        assertThat(links.orderUrl(42L)).isEqualTo("https://shop.test/ar/account/orders/42");
        assertThat(links.retryUrl(42L)).isEqualTo("https://shop.test/ar/account/orders/42?retry=1");

        LocaleContextHolder.setLocale(Locale.forLanguageTag("fr-FR"));
        assertThat(links.orderUrl(42L)).isEqualTo("https://shop.test/en/account/orders/42");
    }
}

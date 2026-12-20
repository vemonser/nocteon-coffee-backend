package com.nocteon.nocteon_api.ai.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.annotation.Tool;

class AiChatPromptContractTest {

    private static final String PROMPT = AiChatService.SYSTEM_PROMPT;
    private static final String LOWER = PROMPT.toLowerCase(Locale.ROOT);

    @Test
    void promptMentionsEveryRegisteredToolName() {
        Set<String> registered = Arrays.stream(AiChatFunctions.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(Tool.class))
                .map(method -> method.getAnnotation(Tool.class).name())
                .filter(name -> !name.isBlank())
                .collect(Collectors.toSet());

        assertThat(registered).containsExactlyInAnyOrder(
                "search_products", "get_product_details", "get_brewing_guide",
                "find_products_for_brewing_method", "get_store_policy",
                "get_my_orders", "get_order_status",
                "propose_add_to_cart", "confirm_cart_proposal");
        assertThat(registered).allSatisfy(name -> assertThat(PROMPT).contains(name));
    }

    @Test
    void promptForbidsInventingFactsAndRawScores() {
        assertThat(LOWER)
                .contains("every product fact must come from a tool")
                .contains("never invent")
                .contains("never mention numeric scores")
                .contains("never claim compatibility without a tool result");
    }

    @Test
    void promptKeepsOrderLookupOwnerOnlyAndGuestsLoginRequired() {
        assertThat(LOWER)
                .contains("only for a logged-in visitor")
                .contains("authenticated account")
                .contains("log in before you can see orders")
                .contains("never invent an order status");
    }

    @Test
    void promptRequiresExplicitCartConfirmationAndVariantClarification() {
        assertThat(LOWER)
                .contains("propose_add_to_cart")
                .contains("confirm_cart_proposal")
                .contains("confirms explicitly")
                .contains("multiple variants")
                .contains("ask which variant")
                .contains("never claim an item is in the cart before confirmation succeeds")
                .contains("local cart action");
    }

    @Test
    void promptAnswersPoliciesOnlyFromPublishedToolResults() {
        assertThat(LOWER)
                .contains("get_store_policy")
                .contains("returned published policy")
                .contains("never invent or infer policy terms");
    }

    @Test
    void promptDeclaresCoffeeBrewingAndStoreServiceScope() {
        assertThat(LOWER)
                .contains("coffee")
                .contains("brewing")
                .contains("store services")
                .contains("orders, cart, policies")
                .contains("unrelated");
    }

    @Test
    void promptPinsLanguageAndConcisenessRules() {
        assertThat(LOWER)
                .contains("unless the visitor wrote in arabic")
                .contains("reply in arabic")
                .contains("120 words");
    }

    @Test
    void promptNoLongerSaysAccountsAreInaccessible() {
        assertThat(LOWER).doesNotContain("you have no access to customer accounts");
    }
}

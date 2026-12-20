package com.nocteon.nocteon_api.ai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.DefaultToolCallingChatOptions;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.context.MessageSource;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.transaction.support.TransactionOperations;

import com.nocteon.nocteon_api.ai.config.AiProperties;
import com.nocteon.nocteon_api.ai.dto.event.AiChatStreamEvent;
import com.nocteon.nocteon_api.ai.exception.AiUnavailableException;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.brewingMethod.repository.BrewingMethodRepository;
import com.nocteon.nocteon_api.cart.proposal.CartActionResponse;
import com.nocteon.nocteon_api.cart.proposal.CartConfirmationChannel;
import com.nocteon.nocteon_api.cart.proposal.CartConfirmationResponse;
import com.nocteon.nocteon_api.cart.proposal.CartProposalResponse;
import com.nocteon.nocteon_api.cart.proposal.CartProposalService;
import com.nocteon.nocteon_api.order.service.CustomerOrderLookup;
import com.nocteon.nocteon_api.product.dto.response.ProductCardResponse;
import com.nocteon.nocteon_api.product.entity.Product;
import com.nocteon.nocteon_api.product.entity.ProductTranslation;
import com.nocteon.nocteon_api.product.enums.ProductType;
import com.nocteon.nocteon_api.product.mapper.ProductResponseMapper;
import com.nocteon.nocteon_api.product.repository.ProductBrewingMethodRepository;
import com.nocteon.nocteon_api.product.repository.ProductRepository;
import com.nocteon.nocteon_api.storePolicy.repository.StorePolicyRepository;

import reactor.core.publisher.Flux;

@ExtendWith(MockitoExtension.class)
class AiChatServiceTest {

    private static final String UNAVAILABLE_KEY = "ai.chat.unavailable";
    private static final String EN = "en";
    private static final String AR = "ar";
    private static final String SID = "11111111-1111-1111-1111-111111111111";

    @Mock private ChatModel chatModel;
    @Mock private AiChatSessionStore sessionStore;
    @Mock private AiChatFunctions functions;
    @Mock private AiProperties properties;
    @Mock private AiSearchService aiSearchService;
    @Mock private ProductRepository productRepository;
    @Mock private ProductResponseMapper productResponseMapper;
    @Mock private BrewingMethodRepository brewingMethodRepository;
    @Mock private ProductBrewingMethodRepository productBrewingMethodRepository;
    @Mock private StorePolicyRepository storePolicyRepository;
    @Mock private CustomerOrderLookup customerOrderLookup;
    @Mock private CartProposalService cartProposalService;
    @Mock private TransactionOperations transactions;

    private MessageSource messageSource;
    private AiChatService service;

    @BeforeEach
    void setUp() {
        messageSource = bundleMessageSource();
        givenModelOptions();

        lenient().when(transactions.execute(any())).thenAnswer(invocation -> {
            org.springframework.transaction.support.TransactionCallback<?> callback =
                    invocation.getArgument(0);
            return callback.doInTransaction(null);
        });

        lenient().when(functions.newTurn(any(AiTurnContext.class))).thenReturn(realFunctions());

        service = new AiChatService(chatModel, sessionStore, functions, properties, messageSource);
    }

    private AiChatFunctions realFunctions() {
        return new AiChatFunctions(
                new CatalogSearch(aiSearchService, productRepository),
                new CoffeeFactSheet(productRepository, transactions),
                new BrewingGuideLookup(brewingMethodRepository),
                new ProductCardBuilder(productRepository, productResponseMapper, transactions),
                new BrewingSuitabilityService(brewingMethodRepository, productBrewingMethodRepository),
                new StorePolicyLookupService(storePolicyRepository),
                customerOrderLookup,
                cartProposalService);
    }

    private static ResourceBundleMessageSource bundleMessageSource() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasenames("messages");
        source.setDefaultEncoding("UTF-8");
        source.setDefaultLocale(Locale.ENGLISH);
        return source;
    }

    private void flags(boolean enabled, boolean chatbotEnabled) {
        lenient().when(properties.isEnabled()).thenReturn(enabled);
        lenient().when(properties.isChatbotEnabled()).thenReturn(chatbotEnabled);
    }

    private void givenModelOptions() {
        lenient().when(chatModel.getOptions())
                .thenReturn(DefaultToolCallingChatOptions.builder().build());
    }

    private static org.springframework.ai.chat.model.ChatResponse reply(String text) {
        return new org.springframework.ai.chat.model.ChatResponse(
                List.of(new Generation(new AssistantMessage(text))));
    }

    private static org.springframework.ai.chat.model.ChatResponse toolCallReply() {
        return new org.springframework.ai.chat.model.ChatResponse(List.of(new Generation(AssistantMessage.builder()
                .toolCalls(List.of(new AssistantMessage.ToolCall(
                        "call-1", "function", "search_products",
                        "{\"query\":\"fruity\",\"limit\":3}")))
                .build())));
    }

    private void streamReturns(String text) {
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(reply(text)));
    }

    private List<AiChatStreamEvent> collect(AiChatStream stream) {
        return stream.events().collectList().block();
    }

    // --- flags ---------------------------------------------------------------------------------

    @Test
    void throwsAiUnavailableWhenMasterSwitchIsOff() {
        flags(false, true);

        assertThatThrownBy(() -> service.stream("hi", "s1", EN, null))
                .isInstanceOf(AiUnavailableException.class);
        verify(chatModel, never()).stream(any(Prompt.class));
    }

    @Test
    void throwsAiUnavailableWhenChatbotDisabled() {
        flags(true, false);

        assertThatThrownBy(() -> service.stream("hi", "s1", EN, null))
                .isInstanceOf(AiUnavailableException.class);
        verify(chatModel, never()).stream(any(Prompt.class));
    }

    // --- streaming happy path --------------------------------------------------------------------

    @Test
    void streamsTextDeltasThenDoneAndStoresTurn() {
        flags(true, true);
        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.just(reply("Hel"), reply("lo")));

        AiChatStream stream = service.stream("hi", SID, EN, null);

        assertThat(stream.sessionId()).isEqualTo(SID);
        assertThat(collect(stream))
                .containsExactly(
                        new AiChatStreamEvent.TextDelta("Hel"),
                        new AiChatStreamEvent.TextDelta("lo"),
                        new AiChatStreamEvent.Done(SID, "stop"));
        verify(sessionStore).append(null, SID, "hi", "Hello");
    }

    @Test
    void guestNonUuidSessionIdIsReplacedWithGeneratedUuid() {
        flags(true, true);
        streamReturns("Hello");

        AiChatStream stream = service.stream("hi", "caller-chosen", EN, null);

        assertThat(stream.sessionId()).isNotEqualTo("caller-chosen");
        assertThat(stream.sessionId()).matches(
                "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
        assertThat(collect(stream)).last()
                .isEqualTo(new AiChatStreamEvent.Done(stream.sessionId(), "stop"));
        verify(sessionStore).append(null, stream.sessionId(), "hi", "Hello");
    }

    @Test
    void authenticatedStreamUsesPrincipalScopedHistoryAndStoreKey() {
        flags(true, true);
        streamReturns("Hello");
        UserPrincipal principal = UserPrincipal.create(User.builder()
                .id(42L).role("CUSTOMER").email("u@example.test").username("u").build());
        when(sessionStore.history(42L, "s1")).thenReturn(List.of());

        collect(service.stream("hi", "s1", EN, principal));

        verify(sessionStore).history(42L, "s1");
        verify(sessionStore).append(42L, "s1", "hi", "Hello");
    }

    @Test
    void generatesSessionIdWhenNoneOrBlankIsSupplied() {
        flags(true, true);
        streamReturns("Hello");

        AiChatStream first = service.stream("hi", null, EN, null);
        assertThat(first.sessionId()).isNotBlank();
        assertThat(collect(first)).last().isEqualTo(new AiChatStreamEvent.Done(first.sessionId(), "stop"));

        AiChatStream second = service.stream("hi", "   ", EN, null);
        assertThat(second.sessionId()).isNotBlank();
        assertThat(collect(second)).last().isEqualTo(new AiChatStreamEvent.Done(second.sessionId(), "stop"));
    }

    @Test
    void blankMessageEmitsDoneEmptyWithoutCallingModelOrStore() {
        flags(true, true);

        AiChatStream stream = service.stream("   ", SID, EN, null);

        assertThat(collect(stream)).containsExactly(new AiChatStreamEvent.Done(SID, "empty"));
        verify(chatModel, never()).stream(any(Prompt.class));
        verify(sessionStore, never()).append(any(), anyString(), anyString(), anyString());
    }

    @Test
    void turnContextCarriesJwtPrincipalAndResolvedLocale() {
        flags(true, true);
        streamReturns("Hello");
        UserPrincipal principal = UserPrincipal.create(User.builder()
                .id(42L).role("CUSTOMER").email("u@example.test").username("u").build());
        when(functions.newTurn(any(AiTurnContext.class))).thenReturn(realFunctions());

        collect(service.stream("مرحبا", "s1", AR, principal));

        ArgumentCaptor<AiTurnContext> captor = ArgumentCaptor.forClass(AiTurnContext.class);
        verify(functions).newTurn(captor.capture());
        assertThat(captor.getValue().sessionId()).isEqualTo("s1");
        assertThat(captor.getValue().userId()).isEqualTo(42L);
        assertThat(captor.getValue().language()).isEqualTo(AR);
        assertThat(captor.getValue().turnId()).isNotBlank();
    }

    @Test
    void historyFromStoreIsSentAndSystemMessagesAreDropped() {
        flags(true, true);
        streamReturns("Hello");
        when(sessionStore.history(null, SID)).thenReturn(List.of(
                new SystemMessage("old system"),
                new UserMessage("earlier"),
                new AssistantMessage("earlier reply")));

        collect(service.stream("hi", SID, EN, null));

        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).stream(prompt.capture());
        List<Message> sent = prompt.getValue().getInstructions();
        assertThat(sent).filteredOn(message -> message.getMessageType() == MessageType.SYSTEM)
                .hasSize(1)
                .noneMatch(message -> message.getText().contains("old system"));
        assertThat(sent).anyMatch(message -> message.getText().contains("earlier"));
    }

    @Test
    void historyStoreFailureStillStreams() {
        flags(true, true);
        streamReturns("Hello");
        when(sessionStore.history(null, SID)).thenThrow(new RuntimeException("redis down"));
        doThrow(new RuntimeException("redis down"))
                .when(sessionStore).append(any(), anyString(), anyString(), anyString());

        assertThat(collect(service.stream("hi", SID, EN, null)))
                .contains(new AiChatStreamEvent.TextDelta("Hello"),
                        new AiChatStreamEvent.Done(SID, "stop"));
    }

    // --- failures ------------------------------------------------------------------------------

    @Test
    void modelErrorBeforeFirstTokenEmitsLocalizedErrorThenDoneError() {
        flags(true, true);
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.error(new RuntimeException("ollama down")));

        List<AiChatStreamEvent> events = collect(service.stream("hi", SID, EN, null));

        assertThat(events).containsExactly(
                new AiChatStreamEvent.StreamError("AI_UNAVAILABLE",
                        messageSource.getMessage(UNAVAILABLE_KEY, null, Locale.ENGLISH)),
                new AiChatStreamEvent.Done(SID, "error"));
        verify(sessionStore, never()).append(any(), anyString(), anyString(), anyString());
    }

    @Test
    void modelErrorBeforeFirstTokenUsesArabicMessage() {
        flags(true, true);
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.error(new RuntimeException("down")));

        List<AiChatStreamEvent> events = collect(service.stream("مرحبا", SID, AR, null));

        AiChatStreamEvent.StreamError error = (AiChatStreamEvent.StreamError) events.get(0);
        assertThat(error.message())
                .isEqualTo(messageSource.getMessage(UNAVAILABLE_KEY, null, Locale.forLanguageTag(AR)))
                .isNotEqualTo(messageSource.getMessage(UNAVAILABLE_KEY, null, Locale.ENGLISH));
        verify(sessionStore, never()).append(any(), anyString(), anyString(), anyString());
    }

    @Test
    void streamFailureAfterTextKeepsPartialTextThenErrorThenDoneError() {
        flags(true, true);
        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.concat(Flux.just(reply("Hel")), Flux.error(new RuntimeException("cut"))));

        List<AiChatStreamEvent> events = collect(service.stream("hi", SID, EN, null));

        assertThat(events).hasSize(3);
        assertThat(events.get(0)).isEqualTo(new AiChatStreamEvent.TextDelta("Hel"));
        assertThat(events.get(1)).isInstanceOf(AiChatStreamEvent.StreamError.class);
        assertThat(events.get(2)).isInstanceOf(AiChatStreamEvent.Done.class);
        assertThat(((AiChatStreamEvent.Done) events.get(2)).finishReason()).isEqualTo("error");
        verify(sessionStore, never()).append(any(), anyString(), anyString(), anyString());
    }

    @Test
    void emptyCompletionEmitsErrorThenDoneError() {
        flags(true, true);
        streamReturns("   ");

        List<AiChatStreamEvent> events = collect(service.stream("hi", SID, EN, null));

        assertThat(events).hasSize(2);
        assertThat(events.get(0)).isInstanceOf(AiChatStreamEvent.StreamError.class);
        assertThat(events.get(1)).isEqualTo(new AiChatStreamEvent.Done(SID, "error"));
        verify(sessionStore, never()).append(any(), anyString(), anyString(), anyString());
    }

    // --- products and cart events ----------------------------------------------------------------

    @Test
    void streamingToolCallCollectsCitedProduct() {
        flags(true, true);
        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.just(toolCallReply()))
                .thenReturn(Flux.just(reply("Try yirgacheffe.")));

        when(aiSearchService.isSearchEnabled()).thenReturn(true);
        when(aiSearchService.semanticCandidates(any(), any(Integer.class)))
                .thenReturn(Map.of(1L, 0.91));
        when(productRepository.findAllByIdInWithDetails(anyList()))
                .thenReturn(List.of(product(1L, "yirgacheffe")));
        when(productRepository.findBySlugInWithCategory(List.of("yirgacheffe")))
                .thenReturn(List.of(product(1L, "yirgacheffe")));
        when(productResponseMapper.buildListResponse(any(), eq(EN)))
                .thenReturn(ProductCardResponse.builder().slug("yirgacheffe").build());

        List<AiChatStreamEvent> events = collect(service.stream("fruity light roast", SID, EN, null));

        assertThat(events).anyMatch(event -> event instanceof AiChatStreamEvent.TextDelta delta
                && delta.delta().equals("Try yirgacheffe."));
        assertThat(events).anyMatch(event -> event instanceof AiChatStreamEvent.Products products
                && products.products().stream().anyMatch(card -> "yirgacheffe".equals(card.getSlug())));
        assertThat(events.get(events.size() - 1)).isEqualTo(new AiChatStreamEvent.Done(SID, "stop"));
    }

    @Test
    void errorTailIncludesSideEffectsBeforeErrorAndDone() {
        flags(true, true);
        AiChatFunctions turn = realFunctions().newTurn(
                new AiTurnContext("s1", "turn-1", null, EN));

        when(aiSearchService.isSearchEnabled()).thenReturn(true);
        when(aiSearchService.semanticCandidates(any(), any(Integer.class)))
                .thenReturn(Map.of(1L, 0.91));
        when(productRepository.findAllByIdInWithDetails(anyList()))
                .thenReturn(List.of(product(1L, "yirgacheffe")));
        when(productRepository.findBySlugInWithCategory(List.of("yirgacheffe")))
                .thenReturn(List.of(product(1L, "yirgacheffe")));
        when(productResponseMapper.buildListResponse(any(), eq(EN)))
                .thenReturn(ProductCardResponse.builder().slug("yirgacheffe").build());
        turn.searchProducts("fruity", 1);

        CartProposalResponse proposal = CartProposalResponse.builder()
                .proposalId("p1").productSlug("yirgacheffe").productName("Yirgacheffe")
                .variantId(10L).variantLabel("250g").quantity(1)
                .unitPrice(new BigDecimal("120.00")).totalPrice(new BigDecimal("120.00"))
                .expiresAt(Instant.parse("2026-12-20T23:00:00Z"))
                .build();
        when(cartProposalService.propose(eq(10L), eq(1), any(AiTurnContext.class),
                org.mockito.ArgumentMatchers.isNull())).thenReturn(proposal);
        turn.proposeAddToCart(10L, 1, null);

        CartConfirmationResponse confirmation = CartConfirmationResponse.builder()
                .proposalId("p1").status("CONFIRMED").channel(CartConfirmationChannel.GUEST_LOCAL)
                .action(CartActionResponse.builder().variantId(10L).quantity(1)
                        .productSlug("yirgacheffe").productName("Yirgacheffe")
                        .variantLabel("250g").unitPrice(new BigDecimal("120.00")).build())
                .build();
        when(cartProposalService.confirm("p1", "s1", null, "turn-1")).thenReturn(confirmation);
        turn.confirmCartProposal("p1");

        List<AiChatStreamEvent> events = service.errorTail(turn, "s1", Locale.ENGLISH);

        assertThat(events).hasSize(5);
        assertThat(events.get(0)).isInstanceOf(AiChatStreamEvent.Products.class);
        assertThat(events.get(1)).isEqualTo(new AiChatStreamEvent.CartProposal(proposal));
        assertThat(events.get(2)).isEqualTo(new AiChatStreamEvent.CartConfirmed(confirmation));
        assertThat(events.get(3)).isEqualTo(new AiChatStreamEvent.StreamError("AI_UNAVAILABLE",
                messageSource.getMessage(UNAVAILABLE_KEY, null, Locale.ENGLISH)));
        assertThat(events.get(4)).isEqualTo(new AiChatStreamEvent.Done("s1", "error"));
    }

    @Test
    void tailEventsIncludeProductsProposalsConfirmationsBeforeDone() {
        flags(true, true);
        AiChatFunctions turn = realFunctions().newTurn(
                new AiTurnContext("s1", "turn-1", null, EN));

        when(aiSearchService.isSearchEnabled()).thenReturn(true);
        when(aiSearchService.semanticCandidates(any(), any(Integer.class)))
                .thenReturn(Map.of(1L, 0.91));
        when(productRepository.findAllByIdInWithDetails(anyList()))
                .thenReturn(List.of(product(1L, "yirgacheffe")));
        when(productRepository.findBySlugInWithCategory(List.of("yirgacheffe")))
                .thenReturn(List.of(product(1L, "yirgacheffe")));
        when(productResponseMapper.buildListResponse(any(), eq(EN)))
                .thenReturn(ProductCardResponse.builder().slug("yirgacheffe").build());
        turn.searchProducts("fruity", 1);

        CartProposalResponse proposal = CartProposalResponse.builder()
                .proposalId("p1").productSlug("yirgacheffe").productName("Yirgacheffe")
                .variantId(10L).variantLabel("250g").quantity(1)
                .unitPrice(new BigDecimal("120.00")).totalPrice(new BigDecimal("120.00"))
                .expiresAt(Instant.parse("2026-12-20T23:00:00Z"))
                .build();
        when(cartProposalService.propose(eq(10L), eq(1), any(AiTurnContext.class),
                org.mockito.ArgumentMatchers.isNull())).thenReturn(proposal);
        turn.proposeAddToCart(10L, 1, null);

        CartConfirmationResponse confirmation = CartConfirmationResponse.builder()
                .proposalId("p1").status("CONFIRMED").channel(CartConfirmationChannel.GUEST_LOCAL)
                .action(CartActionResponse.builder().variantId(10L).quantity(1)
                        .productSlug("yirgacheffe").productName("Yirgacheffe")
                        .variantLabel("250g").unitPrice(new BigDecimal("120.00")).build())
                .build();
        when(cartProposalService.confirm("p1", "s1", null, "turn-1")).thenReturn(confirmation);
        turn.confirmCartProposal("p1");

        List<AiChatStreamEvent> events = service.tailEvents(turn, "s1", Locale.ENGLISH);

        assertThat(events).hasSize(4);
        assertThat(events.get(0)).isInstanceOf(AiChatStreamEvent.Products.class);
        assertThat(((AiChatStreamEvent.Products) events.get(0)).products())
                .extracting(ProductCardResponse::getSlug).containsExactly("yirgacheffe");
        assertThat(events.get(1)).isEqualTo(new AiChatStreamEvent.CartProposal(proposal));
        assertThat(events.get(2)).isEqualTo(new AiChatStreamEvent.CartConfirmed(confirmation));
        assertThat(events.get(3)).isEqualTo(new AiChatStreamEvent.Done("s1", "stop"));
    }

    // --- prompt contract -------------------------------------------------------------------------

    @Test
    void systemPromptForbidsInventingProductData() {
        String prompt = AiChatService.SYSTEM_PROMPT;
        String lower = prompt.toLowerCase(Locale.ROOT);

        assertThat(prompt).containsIgnoringCase("search_products");
        assertThat(prompt).containsIgnoringCase("get_product_details");
        assertThat(lower).contains("never invent");
        assertThat(lower).contains("price");
        assertThat(lower).contains("in stock");
        assertThat(lower).contains("arabic");
    }

    @Test
    void systemPromptRefusesUnsupportedAccountChangesAndRequiresLoginForOrders() {
        String lower = AiChatService.SYSTEM_PROMPT.toLowerCase(Locale.ROOT);

        assertThat(lower).contains("cart");
        assertThat(lower).contains("wishlist");
        assertThat(lower).contains("order");
        assertThat(lower).contains("account");
        assertThat(lower).contains("support");
        assertThat(lower).contains("log in");
    }

    @Test
    void promptToolNamesMatchTheRegisteredToolNames() {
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
        assertThat(AiChatService.SYSTEM_PROMPT)
                .contains("search_products")
                .contains("get_product_details")
                .contains("get_brewing_guide")
                .contains("find_products_for_brewing_method")
                .contains("get_store_policy")
                .contains("get_my_orders")
                .contains("get_order_status")
                .contains("propose_add_to_cart")
                .contains("confirm_cart_proposal");
    }

    @Test
    void systemPromptSearchesBeforeAskingQuestions() {
        String lower = AiChatService.SYSTEM_PROMPT.toLowerCase(Locale.ROOT);

        assertThat(lower).contains("never interrogate").contains("never open by asking");
        assertThat(lower).doesNotContain("ask exactly one clarifying question");
    }

    private static Product product(Long id, String slug) {
        return Product.builder()
                .id(id)
                .slug(slug)
                .productType(ProductType.COFFEE)
                .translations(Set.of(ProductTranslation.builder().language(EN).name("Yirgacheffe").build()))
                .build();
    }
}

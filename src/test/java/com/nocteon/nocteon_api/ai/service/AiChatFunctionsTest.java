package com.nocteon.nocteon_api.ai.service;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionOperations;

import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.brewingMethod.entity.BrewingMethod;
import com.nocteon.nocteon_api.brewingMethod.entity.BrewingMethodTranslation;
import com.nocteon.nocteon_api.brewingMethod.repository.BrewingMethodRepository;
import com.nocteon.nocteon_api.coffeeVariety.entity.CoffeeVariety;
import com.nocteon.nocteon_api.coffeeVariety.entity.CoffeeVarietyTranslation;
import com.nocteon.nocteon_api.farm.entity.Farm;
import com.nocteon.nocteon_api.farm.entity.FarmTranslation;
import com.nocteon.nocteon_api.origin.entity.Origin;
import com.nocteon.nocteon_api.origin.entity.OriginTranslation;
import com.nocteon.nocteon_api.processingMethod.entity.ProcessingMethod;
import com.nocteon.nocteon_api.processingMethod.entity.ProcessingMethodTranslation;
import com.nocteon.nocteon_api.cart.proposal.CartActionResponse;
import com.nocteon.nocteon_api.cart.proposal.CartConfirmationChannel;
import com.nocteon.nocteon_api.cart.proposal.CartConfirmationResponse;
import com.nocteon.nocteon_api.cart.proposal.CartProposalNotFoundException;
import com.nocteon.nocteon_api.cart.proposal.CartProposalResponse;
import com.nocteon.nocteon_api.cart.proposal.CartProposalService;
import com.nocteon.nocteon_api.cart.proposal.CartProposalUnavailableException;
import com.nocteon.nocteon_api.cart.proposal.VariantChoiceRequiredException;
import com.nocteon.nocteon_api.common.exception.notFound.ProductVariantNotFoundException;
import com.nocteon.nocteon_api.common.exception.product.InsufficientStockException;
import com.nocteon.nocteon_api.order.service.CustomerOrderLookup;
import com.nocteon.nocteon_api.product.dto.response.ProductCardResponse;
import com.nocteon.nocteon_api.product.entity.CoffeeDetails;
import com.nocteon.nocteon_api.product.entity.Product;
import com.nocteon.nocteon_api.product.entity.ProductBrewingMethod;
import com.nocteon.nocteon_api.product.entity.ProductOption;
import com.nocteon.nocteon_api.product.entity.ProductOptionTranslation;
import com.nocteon.nocteon_api.product.entity.ProductOptionValue;
import com.nocteon.nocteon_api.product.entity.ProductOptionValueTranslation;
import com.nocteon.nocteon_api.product.entity.ProductTranslation;
import com.nocteon.nocteon_api.product.entity.ProductVariant;
import com.nocteon.nocteon_api.product.enums.ProductType;
import com.nocteon.nocteon_api.product.mapper.ProductResponseMapper;
import com.nocteon.nocteon_api.product.repository.ProductBrewingMethodRepository;
import com.nocteon.nocteon_api.product.repository.ProductRepository;
import com.nocteon.nocteon_api.storePolicy.repository.StorePolicyRepository;
import org.springframework.data.domain.Pageable;
import com.nocteon.nocteon_api.roastLevel.entity.RoastLevel;
import com.nocteon.nocteon_api.roastLevel.entity.RoastLevelTranslation;
import com.nocteon.nocteon_api.tastingNote.entity.TastingNote;
import com.nocteon.nocteon_api.tastingNote.entity.TastingNoteTranslation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * A tool that throws takes the whole turn down with it: Spring AI has no way to hand a model a
 * failed call, so the exception unwinds past the advisor chain and out of the endpoint. Every test
 * here therefore asserts an <em>empty or short value</em> rather than a raised exception, because
 * that is the only contract a tool can honour.
 *
 * <p>The fact strings are asserted against rather than composed from the model's own vocabulary,
 * so a passing test means every number in the string reached the model from the database.
 */
@ExtendWith(MockitoExtension.class)
class AiChatFunctionsTest {

    private static final String EN = "en";
    private static final AiTurnContext TURN = new AiTurnContext("s1", "turn-1", null, EN);

    @Mock private AiSearchService aiSearchService;
    @Mock private ProductRepository productRepository;
    @Mock private ProductResponseMapper productResponseMapper;
    @Mock private BrewingMethodRepository brewingMethodRepository;
    @Mock private ProductBrewingMethodRepository productBrewingMethodRepository;
    @Mock private StorePolicyRepository storePolicyRepository;
    @Mock private CustomerOrderLookup customerOrderLookup;
    @Mock private CartProposalService cartProposalService;
    @Mock private TransactionOperations transactions;

    private AiChatFunctions functions;

    @BeforeEach
    void setUp() {
        // The real transactional boundary, stubbed to run the work inline: the point of these tests
        // is what the tools read and return, not how the read is wrapped.
        lenient().when(transactions.execute(any())).thenAnswer(invocation -> {
            org.springframework.transaction.support.TransactionCallback<?> callback =
                    invocation.getArgument(0);
            return callback.doInTransaction(null);
        });

        // Search on by default, so a test only has to say so when it is exercising the disabled
        // path. `lenient` because most tests do not care and a strict stub would fail them.
        lenient().when(aiSearchService.isSearchEnabled()).thenReturn(true);

        // The collaborators are the real ones over mocked repositories, so the three-state
        // contract, the ranking and the card projection are exercised end to end rather than
        // stubbed out. Only the database boundary is faked.
        functions = newFunctions(new StorePolicyLookupService(storePolicyRepository)).newTurn(TURN);
    }

    private AiChatFunctions newFunctions(StorePolicyLookupService policyLookup) {
        return new AiChatFunctions(
                new CatalogSearch(aiSearchService, productRepository),
                new CoffeeFactSheet(productRepository, transactions),
                new BrewingGuideLookup(brewingMethodRepository),
                new ProductCardBuilder(productRepository, productResponseMapper, transactions),
                new BrewingSuitabilityService(brewingMethodRepository, productBrewingMethodRepository),
                policyLookup,
                customerOrderLookup,
                cartProposalService);
    }

    /** Similarities in the order the vector store returned them, which is not sorted. */
    private static Map<Long, Double> candidates(double... scoreById) {
        Map<Long, Double> candidates = new LinkedHashMap<>();
        for (int i = 0; i < scoreById.length; i++) {
            candidates.put((long) (i + 1), scoreById[i]);
        }
        return candidates;
    }

    // --- search_products: three answers, not two ---------------------------------------------
    //
    // matches | nothing matches | the search could not run.
    //
    // The third is the one that matters. Collapsing it into the second told the model the
    // catalog was empty when in fact we could not look, and it filled the gap with invented
    // coffees — measured live, 5 of 12 turns, one of them a fabricated product slug.

    /** State 1: the search worked and something matched. */
    @Test
    void searchReturnsTheMatchedSlugs() {
        when(aiSearchService.semanticCandidates("fruity", 3)).thenReturn(candidates(0.10, 0.95, 0.42));
        when(productRepository.findAllByIdInWithDetails(anyList())).thenAnswer(call -> List.of(
                product(1L, "weak"),
                product(2L, "strong"),
                product(3L, "middle")));

        assertThat(functions.searchProducts("fruity", 3)).containsExactly("strong", "middle", "weak");
    }

    /**
     * State 2: the search ran and matched nothing. An empty list, so the model can report a
     * truthful "we don't have that" — and must not be tempted to fill the gap.
     */
    @Test
    void searchReportsNoMatchesAsAnEmptyListWhenTheSearchWorked() {
        when(aiSearchService.semanticCandidates(any(), any(Integer.class))).thenReturn(Map.of());

        assertThat(functions.searchProducts("fruity light roast", 3)).isEmpty();
    }

    /**
     * State 3, part one: the feature flag is off, so the catalog cannot be searched at all.
     *
     * <p>This used to answer with an empty list, which is indistinguishable from state 2 — and
     * the model's response to "the catalog has nothing for you" was to invent something.
     */
    @Test
    void searchReportsUnavailableWhenSemanticSearchIsOff() {
        when(aiSearchService.isSearchEnabled()).thenReturn(false);

        List<String> result = functions.searchProducts("fruity light roast", 3);

        assertThat(result).containsExactly(AiChatFunctions.SEARCH_UNAVAILABLE);
        assertThat(result).isNotEmpty();
        verify(aiSearchService, never()).semanticCandidates(any(), any(Integer.class));
    }

    /** State 3, part two: the search threw. Same answer, same reason to give it. */
    @Test
    void searchReportsUnavailableWhenTheEmbeddingModelIsUnreachable() {
        when(aiSearchService.semanticCandidates(any(), any(Integer.class)))
                .thenThrow(new RuntimeException("ollama down"));

        assertThat(functions.searchProducts("anything", 3))
                .containsExactly(AiChatFunctions.SEARCH_UNAVAILABLE);
    }

    /**
     * A failed catalog read is state 3 too: we had candidates and could not resolve them, so we
     * do not know what the catalog holds. The point of the assertion is only that it does not
     * throw — an exception here would unwind through the advisor chain as a 500.
     */
    @Test
    void searchNeverThrowsWhenTheCatalogReadFails() {
        when(aiSearchService.semanticCandidates(any(), any(Integer.class))).thenReturn(Map.of(1L, 0.9));
        when(productRepository.findAllByIdInWithDetails(anyList()))
                .thenThrow(new RuntimeException("connection reset"));

        assertThat(functions.searchProducts("anything", 3))
                .containsExactly(AiChatFunctions.SEARCH_UNAVAILABLE);
    }

    /**
     * The instruction must survive being read by a model: it has to say the search is
     * unavailable and forbid naming a coffee, or it is no better than an empty list.
     */
    @Test
    void theUnavailableInstructionForbidsNamingACoffee() {
        assertThat(AiChatFunctions.SEARCH_UNAVAILABLE.toLowerCase())
                .contains("cannot be searched")
                .contains("do not name a coffee");
    }

    @Test
    void searchNeverThrowsForABlankQuery() {
        assertThat(functions.searchProducts("  ", 3)).isEmpty();

        verify(aiSearchService, never()).semanticCandidates(any(), any(Integer.class));
    }

    @Test
    void searchAsksForAtMostEightCandidates() {
        when(aiSearchService.semanticCandidates(any(), any(Integer.class))).thenReturn(Map.of());

        functions.searchProducts("anything", 50);

        verify(aiSearchService).semanticCandidates("anything", AiChatFunctions.MAX_RESULTS);
    }

    @Test
    void searchNeverAsksForZeroOrFewerCandidates() {
        when(aiSearchService.semanticCandidates(any(), any(Integer.class))).thenReturn(Map.of());

        functions.searchProducts("anything", 0);

        verify(aiSearchService).semanticCandidates("anything", 1);
    }

    /**
     * The unavailable instruction must never reach the product rail. {@link #citedSlugs()} is what
     * {@code AiChatService} renders cards from, and a card resolved from an English instruction
     * sentence would be a broken tile in the storefront.
     */
    @Test
    void anUnavailableSearchIsNotCitedAsACoffee() {
        when(aiSearchService.isSearchEnabled()).thenReturn(false);

        functions.searchProducts("fruity light roast", 3);

        assertThat(functions.citedSlugs()).isEmpty();
        assertThat(functions.cardsFor(functions.citedSlugs(), EN)).isEmpty();
    }

    /**
     * {@code qwen2.5:3b-instruct} emits {@code {"query": "..."}} with no {@code limit} on most
     * calls against this system prompt, and Spring AI hands the absent key to the method as
     * {@code null}. A primitive {@code int} parameter would unbox that into an NPE inside the
     * tool loop, which discards the whole turn — verified live against the model, not assumed.
     */
    @Test
    void searchDefaultsWhenTheModelOmitsTheLimit() {
        when(aiSearchService.semanticCandidates(any(), any(Integer.class))).thenReturn(Map.of());

        assertThat(functions.searchProducts("anything", null)).isEmpty();

        verify(aiSearchService).semanticCandidates("anything", 2);
    }

    /**
     * The score is a similarity — higher is better — and it is consumed as returned. Inverting it
     * here would promote the least similar coffee in the catalog, and a shopper would be the one
     * to notice.
     */
    @Test
    void searchOrdersCandidatesByDescendingSimilarity() {
        when(aiSearchService.semanticCandidates("fruity", 3)).thenReturn(candidates(0.10, 0.95, 0.42));
        when(productRepository.findAllByIdInWithDetails(anyList())).thenAnswer(call -> List.of(
                product(1L, "weak"),
                product(2L, "strong"),
                product(3L, "middle")));

        assertThat(functions.searchProducts("fruity", 3))
                .containsExactly("strong", "middle", "weak");
    }

    @Test
    void searchReturnsNoSlugsForAProductIdTheCatalogNoLongerHolds() {
        when(aiSearchService.semanticCandidates("fruity", 3)).thenReturn(Map.of(99L, 0.9));
        when(productRepository.findAllByIdInWithDetails(anyList())).thenReturn(List.of());

        assertThat(functions.searchProducts("fruity", 3)).isEmpty();
    }

    /** An indexed row can outlive the product being on sale; offering it is an unusable suggestion. */
    @Test
    void searchSkipsInactiveProducts() {
        when(aiSearchService.semanticCandidates("fruity", 3)).thenReturn(candidates(0.9, 0.5));
        Product active = product(1L, "active");
        Product inactive = product(2L, "gone");
        inactive.setActive(false);
        when(productRepository.findAllByIdInWithDetails(anyList()))
                .thenReturn(List.of(active, inactive));

        assertThat(functions.searchProducts("fruity", 3)).containsExactly("active");
    }

    @Test
    void searchRemembersWhatItReturned() {
        when(aiSearchService.semanticCandidates("fruity", 3)).thenReturn(candidates(0.9));
        when(productRepository.findAllByIdInWithDetails(anyList()))
                .thenReturn(List.of(product(1L, "yirgacheffe")));

        functions.searchProducts("fruity", 3);

        assertThat(functions.citedSlugs()).containsExactly("yirgacheffe");
    }

    /** Two turns must not share a collector, or concurrent visitors would swap product rails. */
    @Test
    void eachTurnKeepsItsOwnCitations() {
        when(aiSearchService.semanticCandidates("fruity", 3)).thenReturn(candidates(0.9));
        when(productRepository.findAllByIdInWithDetails(anyList()))
                .thenReturn(List.of(product(1L, "yirgacheffe")));

        functions.searchProducts("fruity", 3);
        AiChatFunctions otherTurn = functions.newTurn(TURN);

        assertThat(otherTurn.citedSlugs()).isEmpty();
        assertThat(functions.citedSlugs()).containsExactly("yirgacheffe");
    }

    /**
     * The three collaborators {@code newTurn()} hands to the next turn are the same instances this
     * one holds. They are stateless, and sharing them is what keeps the per-turn guarantee down to
     * the slug collector — the only mutable state in the whole tool chain.
     */
    @Test
    void aNewTurnInheritsTheStatelessCollaborators() {
        when(aiSearchService.isSearchEnabled()).thenReturn(true);
        when(aiSearchService.semanticCandidates(any(), any(Integer.class)))
                .thenReturn(candidates(0.9));
        when(productRepository.findAllByIdInWithDetails(anyList()))
                .thenReturn(List.of(product(1L, "yirgacheffe")));
        when(productRepository.findBySlugInWithCategory(List.of("yirgacheffe")))
                .thenReturn(List.of(product(1L, "yirgacheffe")));
        when(productResponseMapper.buildListResponse(any(), any()))
                .thenReturn(ProductCardResponse.builder().slug("yirgacheffe").build());

        AiChatFunctions otherTurn = functions.newTurn(TURN);
        otherTurn.searchProducts("fruity", 3);

        // The second turn reads through the same repository mock, so it can only resolve if it
        // really did inherit the collaborators rather than losing them.
        assertThat(otherTurn.citedSlugs()).containsExactly("yirgacheffe");
        assertThat(functions.citedSlugs()).isEmpty();
        assertThat(otherTurn.cardsFor(otherTurn.citedSlugs(), EN)).hasSize(1);
    }

    // --- get_product_details -------------------------------------------------------------------

    @Test
    void detailsReportOnlyDatabaseFacts() {
        when(productRepository.findBySlug("yirgacheffe")).thenReturn(Optional.of(fullCoffee()));

        assertThat(functions.getProductDetails("yirgacheffe"))
                .contains("Yirgacheffe")
                .contains("yirgacheffe")
                .contains("Ethiopia")
                .contains("Konga")
                .contains("Light")
                .contains("Washed")
                .contains("Heirloom")
                .contains("Bergamot")
                .contains("120")
                .contains("180")
                .contains("in stock");
    }

    /**
     * The price is the value a hallucinating model would most plausibly invent, so the arithmetic
     * is pinned: only active variants are quoted, and an inactive variant's price is never
     * mentioned even when it is the highest.
     */
    @Test
    void detailsQuoteOnlyActiveVariantPrices() {
        Product product = fullCoffee();
        product.getVariants().add(ProductVariant.builder()
                .id(30L)
                .price(new BigDecimal("999"))
                .isActive(false)
                .build());

        when(productRepository.findBySlug("yirgacheffe")).thenReturn(Optional.of(product));

        assertThat(functions.getProductDetails("yirgacheffe"))
                .contains("120")
                .contains("180")
                .doesNotContain("999");
    }

    @Test
    void detailsReportAnUnknownPriceRatherThanARetiredOne() {
        Product product = fullCoffee();
        product.getVariants().forEach(variant -> variant.setActive(false));

        when(productRepository.findBySlug("yirgacheffe")).thenReturn(Optional.of(product));

        String details = functions.getProductDetails("yirgacheffe");

        assertThat(details).contains("Price: unknown").doesNotContain("120").doesNotContain("180");
        assertThat(details.toLowerCase(Locale.ROOT)).contains("unavailable");
    }

    @Test
    void detailsOfAnUnknownSlugAreShortAndDoNotThrow() {
        when(productRepository.findBySlug("nope")).thenReturn(Optional.empty());

        assertThat(functions.getProductDetails("nope")).isNotBlank();
    }

    @Test
    void detailsOfADelistedCoffeeCarryNoFactsAtAll() {
        Product product = fullCoffee();
        product.setActive(false);

        when(productRepository.findBySlug("yirgacheffe")).thenReturn(Optional.of(product));

        assertThat(functions.getProductDetails("yirgacheffe"))
                .doesNotContain("Ethiopia")
                .doesNotContain("120");
    }

    @Test
    void detailsNeverThrowWhenTheCatalogReadFails() {
        when(productRepository.findBySlug(any())).thenThrow(new RuntimeException("db down"));

        assertThat(functions.getProductDetails("yirgacheffe")).isNotBlank();
    }

    @Test
    void detailsOfANullSlugDoNotThrow() {
        assertThat(functions.getProductDetails(null)).isNotBlank();

        verify(productRepository, never()).findBySlug(any());
    }

    // --- get_brewing_guide -----------------------------------------------------------------------

    @Test
    void brewingGuideReturnsTheStoredDescription() {
        when(brewingMethodRepository.findBySlugWithTranslations("v60"))
                .thenReturn(Optional.of(brewingMethod("v60", "Pour-over", "Brew slowly in a cone.")));

        assertThat(functions.getBrewingGuide("v60")).contains("Brew slowly in a cone.");
    }

    /** The slug is what the model has, so the lookup has to be tolerant of its casing. */
    @Test
    void brewingGuideNormalisesTheMethodSlug() {
        when(brewingMethodRepository.findBySlugWithTranslations("french-press"))
                .thenReturn(Optional.of(brewingMethod("french-press", "French press", "Steep four minutes.")));

        assertThat(functions.getBrewingGuide("French-Press")).contains("Steep four minutes.");
    }

    @Test
    void brewingGuideOfAnUnknownMethodIsShortAndDoesNotThrow() {
        when(brewingMethodRepository.findBySlugWithTranslations("aeropress-pro"))
                .thenReturn(Optional.empty());

        assertThat(functions.getBrewingGuide("aeropress-pro")).isNotBlank();
    }

    @Test
    void brewingGuideNeverThrowsWhenTheCatalogReadFails() {
        when(brewingMethodRepository.findBySlugWithTranslations(any()))
                .thenThrow(new RuntimeException("db down"));

        assertThat(functions.getBrewingGuide("v60")).isNotBlank();
    }

    @Test
    void brewingGuideOfANullMethodDoesNotThrow() {
        assertThat(functions.getBrewingGuide(null)).isNotBlank();
    }

    // --- card resolution ----------------------------------------------------------------------

    @Test
    void cardsResolveInTheOrderTheToolsReturnedThem() {
        Product first = product(1L, "strong");
        Product second = product(2L, "middle");
        when(productRepository.findBySlugInWithCategory(List.of("strong", "middle")))
                .thenReturn(List.of(second, first));
        when(productResponseMapper.buildListResponse(first, EN))
                .thenReturn(ProductCardResponse.builder().slug("strong").build());
        when(productResponseMapper.buildListResponse(second, EN))
                .thenReturn(ProductCardResponse.builder().slug("middle").build());

        assertThat(functions.cardsFor(List.of("strong", "middle"), EN))
                .extracting(ProductCardResponse::getSlug)
                .containsExactly("strong", "middle");
    }

    @Test
    void cardsDropASlugTheCatalogNoLongerHolds() {
        Product held = product(1L, "strong");
        when(productRepository.findBySlugInWithCategory(List.of("strong", "gone")))
                .thenReturn(List.of(held));
        when(productResponseMapper.buildListResponse(held, EN))
                .thenReturn(ProductCardResponse.builder().slug("strong").build());

        assertThat(functions.cardsFor(List.of("strong", "gone"), EN))
                .extracting(ProductCardResponse::getSlug)
                .containsExactly("strong");
    }

    @Test
    void cardsAreEmptyWhenTheToolsFoundNothing() {
        assertThat(functions.cardsFor(List.of(), EN)).isEmpty();

        verify(productRepository, never()).findBySlugInWithCategory(anyList());
    }

    @Test
    void cardsAreEmptyForANullSlugList() {
        assertThat(functions.cardsFor(null, EN)).isEmpty();
    }

    @Test
    void cardResolutionNeverThrowsWhenTheCatalogReadFails() {
        when(productRepository.findBySlugInWithCategory(anyList()))
                .thenThrow(new RuntimeException("db down"));

        assertThat(functions.cardsFor(List.of("strong"), EN)).isEmpty();
    }

    @Test
    void cardResolutionSkipsASlugTheMapperCannotProject() {
        Product product = product(1L, "strong");
        when(productRepository.findBySlugInWithCategory(List.of("strong"))).thenReturn(List.of(product));
        when(productResponseMapper.buildListResponse(any(), any())).thenReturn(null);

        assertThat(functions.cardsFor(List.of("strong"), EN)).isEmpty();
    }

    // --- find_products_for_brewing_method --------------------------------------------------------

    @Test
    void brewingMethodSearchReturnsRankedSlugsAndLabelsWithoutRawScores() {
        when(brewingMethodRepository.findBySlugWithTranslations("turkish"))
                .thenReturn(Optional.of(brewingMethod("turkish", "Turkish", "Guide")));
        Product first = product(1L, "brazil-mogiana");
        Product second = product(2L, "colombia-huila");
        when(productBrewingMethodRepository.findRankedActiveByBrewingMethodSlug(
                eq("turkish"), any(Pageable.class)))
                .thenReturn(List.of(link(first, 98), link(second, 80)));

        String result = functions.findProductsForBrewingMethod("قهوة تركي", 3);

        assertThat(result)
                .contains("1. brazil-mogiana — Excellent match — best for this method")
                .contains("2. colombia-huila — Very good match")
                .doesNotContain("98")
                .doesNotContain("80");
        assertThat(functions.citedSlugs()).containsExactly("brazil-mogiana", "colombia-huila");
    }

    @Test
    void brewingMethodSearchExcludesBelowThresholdAndReportsNoMatch() {
        when(brewingMethodRepository.findBySlugWithTranslations("turkish"))
                .thenReturn(Optional.of(brewingMethod("turkish", "Turkish", "Guide")));
        when(productBrewingMethodRepository.findRankedActiveByBrewingMethodSlug(
                eq("turkish"), any(Pageable.class)))
                .thenReturn(List.of(link(product(1L, "weak"), 69)));

        String result = functions.findProductsForBrewingMethod("turkish", 3);

        assertThat(result.toLowerCase(Locale.ROOT)).contains("no catalog coffee");
        assertThat(functions.citedSlugs()).isEmpty();
    }

    @Test
    void brewingMethodSearchListsAvailableMethodsForUnknownMethod() {
        when(brewingMethodRepository.findBySlugWithTranslations("unknown-method"))
                .thenReturn(Optional.empty());
        when(brewingMethodRepository.findAllWithTranslations())
                .thenReturn(List.of(
                        brewingMethod("v60", "V60", "Guide"),
                        brewingMethod("turkish", "Turkish", "Guide")));

        String result = functions.findProductsForBrewingMethod("unknown-method", 3);

        assertThat(result).contains("v60").contains("turkish");
        assertThat(functions.citedSlugs()).isEmpty();
    }

    @Test
    void brewingMethodSearchNeverThrowsWhenRepositoryFails() {
        when(brewingMethodRepository.findBySlugWithTranslations("turkish"))
                .thenThrow(new RuntimeException("db down"));

        assertThat(functions.findProductsForBrewingMethod("turkish", 3))
                .isEqualTo(AiChatFunctions.BREWING_UNAVAILABLE);
    }

    @Test
    void productDetailsIncludeActiveVariantsWithVariantIdsAndStock() {
        Product product = fullCoffee();
        ProductVariant active = product.getVariants().stream()
                .filter(v -> v.getId().equals(10L)).findFirst().orElseThrow();
        ProductOption option = ProductOption.builder()
                .id(1L)
                .slug("weight")
                .translations(new HashSet<>(Set.of(ProductOptionTranslation.builder()
                        .language(EN).name("Weight").build())))
                .build();
        ProductOptionValue value = ProductOptionValue.builder()
                .id(1L)
                .option(option)
                .slug("250g")
                .translations(new HashSet<>(Set.of(ProductOptionValueTranslation.builder()
                        .language(EN).value("250g").build())))
                .build();
        active.setOptionValues(new HashSet<>(Set.of(value)));
        ProductVariant retired = ProductVariant.builder()
                .id(30L).price(new BigDecimal("99")).isActive(false).stockQuantity(9).build();
        product.getVariants().add(retired);
        when(productRepository.findBySlug("yirgacheffe")).thenReturn(Optional.of(product));

        String details = functions.getProductDetails("yirgacheffe");

        assertThat(details)
                .contains("variantId=10")
                .contains("Weight: 250g")
                .contains("Stock: 5")
                .doesNotContain("variantId=30");
    }

    @Test
    void productDetailsIncludeSuitabilityLabelsWithoutRawScores() {
        Product product = fullCoffee();
        product.getBrewingMethods().add(link(product, 98));
        when(productRepository.findBySlug("yirgacheffe")).thenReturn(Optional.of(product));

        String details = functions.getProductDetails("yirgacheffe");

        assertThat(details)
                .contains("Brewing suitability:")
                .contains("Turkish")
                .contains("Excellent match")
                .doesNotContain("98");
    }

    // --- get_store_policy ------------------------------------------------------------------------

    @Test
    void storePolicyToolUsesTurnLanguage() {
        StorePolicyLookupService policyLookup = org.mockito.Mockito.mock(StorePolicyLookupService.class);
        when(policyLookup.policyFor("returns", "ar"))
                .thenReturn("Store policy: الإرجاع والاسترداد\nالإرجاع خلال 14 يوماً.");
        AiChatFunctions turn = newFunctions(policyLookup)
                .newTurn(new AiTurnContext("s1", "t2", null, "ar"));

        assertThat(turn.getStorePolicy("returns")).contains("الإرجاع والاسترداد");
        verify(policyLookup).policyFor("returns", "ar");
    }

    @Test
    void storePolicyToolNeverThrows() {
        StorePolicyLookupService policyLookup = org.mockito.Mockito.mock(StorePolicyLookupService.class);
        when(policyLookup.policyFor("returns", EN)).thenThrow(new RuntimeException("db down"));
        AiChatFunctions turn = newFunctions(policyLookup).newTurn(TURN);

        assertThat(turn.getStorePolicy("returns")).isEqualTo(AiChatFunctions.POLICY_UNAVAILABLE);
    }

    @Test
    void productDetailsAndBrewingToolUseTheTurnLanguage() {
        Product product = fullCoffee();
        product.getTranslations().add(ProductTranslation.builder()
                .language("ar").name("يرجاشيف").build());
        BrewingMethod turkish = BrewingMethod.builder()
                .id(2L)
                .slug("turkish")
                .translations(List.of(
                        BrewingMethodTranslation.builder().language(EN).name("Turkish")
                                .description("English guide").build(),
                        BrewingMethodTranslation.builder().language("ar").name("قهوة تركي")
                                .description("دليل عربي").build()))
                .build();
        product.getBrewingMethods().add(ProductBrewingMethod.builder()
                .id(1L).product(product).brewingMethod(turkish).score(98).build());
        when(productRepository.findBySlug("yirgacheffe")).thenReturn(Optional.of(product));
        when(brewingMethodRepository.findBySlugWithTranslations("turkish"))
                .thenReturn(Optional.of(turkish));
        when(productBrewingMethodRepository.findRankedActiveByBrewingMethodSlug(
                eq("turkish"), any(Pageable.class)))
                .thenReturn(List.of(ProductBrewingMethod.builder()
                        .id(1L).product(product(1L, "brazil-mogiana"))
                        .brewingMethod(turkish).score(98).build()));
        AiChatFunctions arabicTurn = functions.newTurn(
                new AiTurnContext("s1", "t-ar", null, "ar"));

        assertThat(arabicTurn.getProductDetails("yirgacheffe"))
                .contains("الأنسب / ممتازة جدًا")
                .contains("قهوة تركي")
                .doesNotContain("Excellent match");
        assertThat(arabicTurn.findProductsForBrewingMethod("turkish", 3))
                .contains("الأنسب / ممتازة جدًا")
                .contains("قهوة تركي")
                .doesNotContain("Excellent match");
    }

    @Test
    void brewingGuideUsesTheTurnLanguage() {
        when(brewingMethodRepository.findBySlugWithTranslations("v60"))
                .thenReturn(Optional.of(BrewingMethod.builder()
                        .id(1L).slug("v60")
                        .translations(List.of(
                                BrewingMethodTranslation.builder().language(EN).name("V60")
                                        .description("English guide").build(),
                                BrewingMethodTranslation.builder().language("ar").name("V60")
                                        .description("دليل عربي").build()))
                        .build()));
        AiChatFunctions arabicTurn = functions.newTurn(
                new AiTurnContext("s1", "t-guide", null, "ar"));

        assertThat(arabicTurn.getBrewingGuide("v60")).contains("دليل عربي");
    }

    @Test
    void toolCallsAreCappedPerTurnAndResetForNextTurn() {
        when(brewingMethodRepository.findBySlugWithTranslations(any()))
                .thenReturn(Optional.empty());
        for (int i = 0; i < 8; i++) {
            assertThat(functions.getBrewingGuide("v60"))
                    .isNotEqualTo(AiChatFunctions.TOOL_LIMIT_REACHED);
        }

        assertThat(functions.getBrewingGuide("v60")).isEqualTo(AiChatFunctions.TOOL_LIMIT_REACHED);
        assertThat(functions.searchProducts("fruity", 3))
                .containsExactly(AiChatFunctions.TOOL_LIMIT_REACHED);
        verify(aiSearchService, never()).semanticCandidates(any(), any(Integer.class));

        AiChatFunctions nextTurn = functions.newTurn(TURN);
        assertThat(nextTurn.getBrewingGuide("v60"))
                .isNotEqualTo(AiChatFunctions.TOOL_LIMIT_REACHED);
    }

    // --- get_my_orders / get_order_status --------------------------------------------------------

    @Test
    void guestOrderToolsReturnLoginInstructionWithoutCallingRepository() {
        AiChatFunctions turn = functions.newTurn(new AiTurnContext("s1", "t-guest", null, EN));

        assertThat(turn.getMyOrders(5)).isEqualTo(CustomerOrderLookup.LOGIN_REQUIRED);
        assertThat(turn.getOrderStatus("ORD-1")).isEqualTo(CustomerOrderLookup.LOGIN_REQUIRED);
        verifyNoInteractions(customerOrderLookup);
    }

    @Test
    void authenticatedOrderToolsUseJwtUserIdAndLanguage() {
        UserPrincipal principal = UserPrincipal.create(User.builder()
                .id(42L).role("CUSTOMER").email("order-user@example.test").username("order-user").build());
        when(customerOrderLookup.recentOrders(42L, 5, "ar")).thenReturn("RECENT");
        when(customerOrderLookup.orderStatus(42L, "ORD-1", "ar")).thenReturn("STATUS");
        AiChatFunctions turn = functions.newTurn(
                new AiTurnContext("s1", "t-auth", principal, "ar"));

        assertThat(turn.getMyOrders(5)).isEqualTo("RECENT");
        assertThat(turn.getOrderStatus("ORD-1")).isEqualTo("STATUS");
        verify(customerOrderLookup).recentOrders(42L, 5, "ar");
        verify(customerOrderLookup).orderStatus(42L, "ORD-1", "ar");
    }

    @Test
    void orderToolsNeverThrow() {
        UserPrincipal principal = UserPrincipal.create(User.builder()
                .id(42L).role("CUSTOMER").email("order-user@example.test").username("order-user").build());
        when(customerOrderLookup.recentOrders(42L, 3, EN)).thenThrow(new RuntimeException("db down"));
        when(customerOrderLookup.orderStatus(42L, "ORD-1", EN)).thenThrow(new RuntimeException("db down"));
        AiChatFunctions turn = functions.newTurn(new AiTurnContext("s1", "t-err", principal, EN));

        assertThat(turn.getMyOrders(3)).isEqualTo(CustomerOrderLookup.ORDER_UNAVAILABLE);
        assertThat(turn.getOrderStatus("ORD-1")).isEqualTo(CustomerOrderLookup.ORDER_UNAVAILABLE);
    }

    // --- propose_add_to_cart / confirm_cart_proposal ---------------------------------------------

    private static CartProposalResponse proposalResponse() {
        return CartProposalResponse.builder()
                .proposalId("p1").productSlug("brazil-mogiana").productName("Brazil Mogiana")
                .variantId(10L).variantLabel("Weight: 250g").quantity(2)
                .unitPrice(new BigDecimal("120.00")).totalPrice(new BigDecimal("240.00"))
                .expiresAt(java.time.Instant.parse("2026-12-20T22:45:00Z"))
                .build();
    }

    private static CartActionResponse actionResponse() {
        return CartActionResponse.builder()
                .variantId(10L).quantity(2).productSlug("brazil-mogiana")
                .productName("Brazil Mogiana").variantLabel("Weight: 250g")
                .unitPrice(new BigDecimal("120.00"))
                .build();
    }

    @Test
    void proposeRecordsProposalAndDoesNotClaimAdded() {
        when(cartProposalService.propose(eq(10L), eq(2), any(AiTurnContext.class), org.mockito.ArgumentMatchers.isNull()))
                .thenReturn(proposalResponse());

        String result = functions.proposeAddToCart(10L, 2, null);

        assertThat(result.toLowerCase(Locale.ROOT)).contains("proposal").contains("confirm").contains("p1");
        assertThat(functions.proposals())
                .extracting(CartProposalResponse::getProposalId)
                .containsExactly("p1");
        assertThat(functions.confirmations()).isEmpty();
        verify(cartProposalService).propose(eq(10L), eq(2), any(AiTurnContext.class),
                org.mockito.ArgumentMatchers.isNull());
    }

    @Test
    void proposeRejectsInvalidQuantityWithoutCallingService() {
        assertThat(functions.proposeAddToCart(10L, 0, null).toLowerCase(Locale.ROOT)).contains("quantity");
        assertThat(functions.proposeAddToCart(null, 2, null).toLowerCase(Locale.ROOT)).contains("variant");
        assertThat(functions.proposals()).isEmpty();
        verifyNoInteractions(cartProposalService);
    }

    @Test
    void proposeReturnsInstructionOnStockVariantAndRedisErrors() {
        when(cartProposalService.propose(eq(10L), eq(9), any(AiTurnContext.class), org.mockito.ArgumentMatchers.isNull()))
                .thenThrow(new InsufficientStockException(4));
        assertThat(functions.proposeAddToCart(10L, 9, null).toLowerCase(Locale.ROOT))
                .contains("stock").doesNotContain("in your cart");

        when(cartProposalService.propose(eq(10L), eq(1), any(AiTurnContext.class), org.mockito.ArgumentMatchers.isNull()))
                .thenThrow(new ProductVariantNotFoundException());
        assertThat(functions.proposeAddToCart(10L, 1, null).toLowerCase(Locale.ROOT))
                .contains("variant");

        when(cartProposalService.propose(eq(10L), eq(1), any(AiTurnContext.class), org.mockito.ArgumentMatchers.isNull()))
                .thenThrow(new CartProposalUnavailableException());
        assertThat(functions.proposeAddToCart(10L, 1, null).toLowerCase(Locale.ROOT))
                .contains("unavailable");

        when(cartProposalService.propose(eq(10L), eq(1), any(AiTurnContext.class), org.mockito.ArgumentMatchers.isNull()))
                .thenThrow(new RuntimeException("boom"));
        assertThat(functions.proposeAddToCart(10L, 1, null).toLowerCase(Locale.ROOT))
                .contains("unavailable");
        assertThat(functions.proposals()).isEmpty();
    }

    @Test
    void proposePassesVisitorSelectionAndReturnsVariantClarification() {
        when(cartProposalService.propose(eq(10L), eq(1), any(AiTurnContext.class), eq("250g")))
                .thenReturn(proposalResponse());
        assertThat(functions.proposeAddToCart(10L, 1, "250g")).contains("pending cart proposal");
        verify(cartProposalService).propose(eq(10L), eq(1), any(AiTurnContext.class), eq("250g"));

        when(cartProposalService.propose(eq(10L), eq(1), any(AiTurnContext.class), org.mockito.ArgumentMatchers.isNull()))
                .thenThrow(new VariantChoiceRequiredException(
                        "This product has multiple variants. Ask the visitor: variantId=10, variantId=20."));
        String result = functions.proposeAddToCart(10L, 1, null);
        assertThat(result).contains("multiple variants").contains("variantId=10").contains("variantId=20");
        assertThat(functions.proposals()).hasSize(1);
    }

    @Test
    void confirmRecordsConfirmationForServerAndGuest() {
        CartConfirmationResponse server = CartConfirmationResponse.builder()
                .proposalId("p1").status("CONFIRMED").channel(CartConfirmationChannel.SERVER_CART)
                .action(actionResponse()).cartItemCount(2).cartTotal(new BigDecimal("240.00")).build();
        when(cartProposalService.confirm("p1", "s1", null, "turn-1")).thenReturn(server);

        String serverText = functions.confirmCartProposal("p1");

        assertThat(serverText.toLowerCase(Locale.ROOT)).contains("confirmed");
        assertThat(functions.confirmations()).containsExactly(server);

        CartConfirmationResponse guest = CartConfirmationResponse.builder()
                .proposalId("p2").status("CONFIRMED").channel(CartConfirmationChannel.GUEST_LOCAL)
                .action(actionResponse()).build();
        when(cartProposalService.confirm("p2", "s1", null, "turn-1")).thenReturn(guest);

        String guestText = functions.confirmCartProposal("p2");

        assertThat(guestText.toLowerCase(Locale.ROOT)).contains("local").contains("confirmed");
        assertThat(functions.confirmations()).containsExactly(server, guest);
    }

    @Test
    void confirmRejectsSameTurnAndExpiredViaInstruction() {
        when(cartProposalService.confirm("p1", "s1", null, "turn-1"))
                .thenThrow(new CartProposalNotFoundException());

        String result = functions.confirmCartProposal("p1");

        assertThat(result.toLowerCase(Locale.ROOT)).contains("no longer available");
        assertThat(functions.confirmations()).isEmpty();
    }

    @Test
    void confirmWithoutProposalIdResolvesLatestPendingProposal() {
        CartConfirmationResponse guest = CartConfirmationResponse.builder()
                .proposalId("p1").status("CONFIRMED").channel(CartConfirmationChannel.GUEST_LOCAL)
                .action(actionResponse()).build();
        when(cartProposalService.confirmLatest("s1", null, "turn-1")).thenReturn(guest);

        String result = functions.confirmCartProposal(null);

        assertThat(result.toLowerCase(Locale.ROOT)).contains("local").contains("confirmed");
        assertThat(functions.confirmations()).containsExactly(guest);
        verify(cartProposalService).confirmLatest("s1", null, "turn-1");
    }

    @Test
    void confirmReportsStockChangeAndVariantUnavailable() {
        when(cartProposalService.confirm("p1", "s1", null, "turn-1"))
                .thenThrow(new InsufficientStockException(1));
        String stock = functions.confirmCartProposal("p1");
        assertThat(stock.toLowerCase(Locale.ROOT)).contains("stock").contains("1");

        when(cartProposalService.confirm("p2", "s1", null, "turn-1"))
                .thenThrow(new ProductVariantNotFoundException());
        String variant = functions.confirmCartProposal("p2");
        assertThat(variant.toLowerCase(Locale.ROOT)).contains("variant").contains("no longer available");
        assertThat(functions.confirmations()).isEmpty();
    }

    @Test
    void confirmNeverThrows() {
        when(cartProposalService.confirmLatest("s1", null, "turn-1"))
                .thenThrow(new CartProposalNotFoundException());
        assertThat(functions.confirmCartProposal("  ").toLowerCase(Locale.ROOT))
                .contains("no longer available");

        when(cartProposalService.confirm("boom", "s1", null, "turn-1"))
                .thenThrow(new RuntimeException("boom"));
        assertThat(functions.confirmCartProposal("boom").toLowerCase(Locale.ROOT))
                .contains("unavailable");
    }

    // --- fixtures ---------------------------------------------------------------------------------

    private static ProductBrewingMethod link(Product product, int score) {
        return ProductBrewingMethod.builder()
                .id(1L)
                .product(product)
                .brewingMethod(brewingMethod("turkish", "Turkish", "Guide"))
                .score(score)
                .build();
    }

    private static Product fullCoffee() {
        Product product = product(1L, "yirgacheffe");
        product.getTranslations().add(ProductTranslation.builder()
                .language(EN)
                .name("Yirgacheffe")
                .build());

        product.setOrigin(Origin.builder().id(1L).slug("ethiopia")
                .translations(List.of(OriginTranslation.builder().language(EN).name("Ethiopia").build()))
                .build());
        product.setFarm(Farm.builder().id(1L).slug("konga")
                .translations(List.of(FarmTranslation.builder().language(EN).name("Konga").build()))
                .build());

        product.setCoffeeDetails(CoffeeDetails.builder()
                .id(1L)
                .roastLevel(RoastLevel.builder().id(1L).slug("light-roast")
                        .translations(List.of(
                                RoastLevelTranslation.builder().language(EN).name("Light").build()))
                        .build())
                .processingMethod(ProcessingMethod.builder().id(1L).slug("washed")
                        .translations(List.of(
                                ProcessingMethodTranslation.builder().language(EN).name("Washed").build()))
                        .build())
                .coffeeVariety(CoffeeVariety.builder().id(1L).slug("heirloom")
                        .translations(List.of(
                                CoffeeVarietyTranslation.builder().language(EN).name("Heirloom").build()))
                        .build())
                .build());

        product.getTastingNotes().add(TastingNote.builder().slug("bergamot")
                .translations(List.of(
                        TastingNoteTranslation.builder().language(EN).name("Bergamot").build()))
                .build());

        product.getVariants().add(ProductVariant.builder()
                .id(10L).price(new BigDecimal("120")).isActive(true).stockQuantity(5).build());
        product.getVariants().add(ProductVariant.builder()
                .id(20L).price(new BigDecimal("180")).isActive(true).stockQuantity(2).build());

        return product;
    }

    private static Product product(Long id, String slug) {
        return Product.builder()
                .id(id)
                .slug(slug)
                .productType(ProductType.COFFEE)
                .build();
    }

    private static BrewingMethod brewingMethod(String slug, String name, String description) {
        return BrewingMethod.builder()
                .id(1L)
                .slug(slug)
                .translations(List.of(BrewingMethodTranslation.builder()
                        .language(EN)
                        .name(name)
                        .description(description)
                        .build()))
                .build();
    }
}
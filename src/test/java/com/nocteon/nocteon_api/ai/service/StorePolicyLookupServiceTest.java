package com.nocteon.nocteon_api.ai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.nocteon.nocteon_api.storePolicy.entity.StorePolicy;
import com.nocteon.nocteon_api.storePolicy.entity.StorePolicyTranslation;
import com.nocteon.nocteon_api.storePolicy.repository.StorePolicyRepository;

@ExtendWith(MockitoExtension.class)
class StorePolicyLookupServiceTest {

    @Mock private StorePolicyRepository storePolicyRepository;

    private StorePolicyLookupService service;

    @BeforeEach
    void setUp() {
        service = new StorePolicyLookupService(storePolicyRepository);
    }

    private static StorePolicy policy(String slug, boolean published, String enTitle, String enContent,
            String arTitle, String arContent) {
        return StorePolicy.builder()
                .id(1L)
                .slug(slug)
                .isPublished(published)
                .version(1)
                .translations(List.of(
                        StorePolicyTranslation.builder().language("en").title(enTitle).content(enContent).build(),
                        StorePolicyTranslation.builder().language("ar").title(arTitle).content(arContent).build()))
                .build();
    }

    private StorePolicy returns() {
        return policy("returns", true, "Returns & Refunds", "Return within 14 days.",
                "الإرجاع والاسترداد", "الإرجاع خلال 14 يوماً.");
    }

    private StorePolicy internal() {
        return policy("internal", false, "Internal Note", "Secret unpublished text.",
                "ملاحظة داخلية", "نص داخلي غير منشور.");
    }

    @Test
    void findsPublishedPolicyBySlugInEnglish() {
        when(storePolicyRepository.findAllPublished()).thenReturn(List.of(returns(), internal()));

        String result = service.policyFor("returns", "en");

        assertThat(result).isEqualTo("Store policy: Returns & Refunds\nReturn within 14 days.");
        assertThat(result).doesNotContain("Secret unpublished text");
    }

    @Test
    void findsPublishedPolicyByTitleAndArabicAliasInArabic() {
        when(storePolicyRepository.findAllPublished()).thenReturn(List.of(returns()));

        assertThat(service.policyFor("Returns & Refunds", "en"))
                .contains("Returns & Refunds").contains("Return within 14 days.");
        assertThat(service.policyFor("سياسة الاسترجاع", "ar"))
                .contains("الإرجاع والاسترداد").contains("الإرجاع خلال 14 يوماً.")
                .doesNotContain("Return within 14 days");
    }

    @Test
    void unpublishedPolicyIsNeverReturned() {
        when(storePolicyRepository.findAllPublished()).thenReturn(List.of(returns(), internal()));

        String result = service.policyFor("internal", "en");

        assertThat(result).doesNotContain("Secret unpublished text").doesNotContain("Internal Note");
        assertThat(result).contains("returns");
    }

    @Test
    void unknownOrBlankTopicListsPublishedTopics() {
        when(storePolicyRepository.findAllPublished()).thenReturn(List.of(returns(), internal()));

        assertThat(service.policyFor("unknown-topic", "en"))
                .contains("returns")
                .doesNotContain("internal")
                .doesNotContain("Secret unpublished text");
        assertThat(service.policyFor("   ", "en"))
                .contains("returns")
                .doesNotContain("Secret unpublished text");
    }

    @Test
    void noPublishedPoliciesReturnsNoApprovedInstruction() {
        when(storePolicyRepository.findAllPublished()).thenReturn(List.of());

        assertThat(service.policyFor("returns", "en"))
                .isEqualTo(StorePolicyLookupService.NO_PUBLISHED_POLICY);
    }

    @Test
    void unknownLanguageFallsBackToAvailableTranslation() {
        when(storePolicyRepository.findAllPublished()).thenReturn(List.of(returns()));

        assertThat(service.policyFor("returns", "fr")).contains("Returns & Refunds");
    }

    @Test
    void publishedPolicyWithoutBothLanguagesIsIgnored() {
        StorePolicy onlyEnglish = StorePolicy.builder()
                .id(2L).slug("partial").isPublished(true).version(1)
                .translations(List.of(StorePolicyTranslation.builder()
                        .language("en").title("Partial").content("English only").build()))
                .build();
        when(storePolicyRepository.findAllPublished()).thenReturn(List.of(onlyEnglish));

        assertThat(service.policyFor("partial", "en"))
                .isEqualTo(StorePolicyLookupService.NO_PUBLISHED_POLICY);
    }

    @Test
    void partiallyTranslatedPolicyIsNotListedAlongsideValidPolicy() {
        StorePolicy partial = StorePolicy.builder()
                .id(2L).slug("partial").isPublished(true).version(1)
                .translations(List.of(StorePolicyTranslation.builder()
                        .language("ar").title("جزئي").content("عربي فقط").build()))
                .build();
        when(storePolicyRepository.findAllPublished()).thenReturn(List.of(returns(), partial));

        assertThat(service.policyFor("missing", "en"))
                .contains("returns")
                .doesNotContain("partial");
    }

    @Test
    void repositoryFailurePropagatesToTheTool() {
        when(storePolicyRepository.findAllPublished()).thenThrow(new RuntimeException("db down"));

        assertThatThrownBy(() -> service.policyFor("returns", "en"))
                .isInstanceOf(RuntimeException.class);
    }
}

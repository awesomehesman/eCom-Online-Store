package com.enterprise.fashion.ecommerce.category.qualification.model;

import java.util.UUID;

import com.enterprise.fashion.ecommerce.category.domain.model.Category;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryId;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryLabel;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryLifecycle;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryPlacement;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryReference;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * F04: Qualification tests using production domain model classes.
 * Tests Category identity, label normalization, and reference construction.
 */
class CategoryModelTest {
    private static final String ID = "87654321-abcd-4123-8123-0123456789ab";

    @Test
    void initialReferenceUsesStableCanonicalIdentityAndFixedFacts() {
        var id = CategoryId.parse(ID);
        var category = Category.createRoot(id, CategoryLabel.prepare("  Synthetic   Group "));
        assertThat(category.reference()).isEqualTo(new CategoryReference(id, ID, "Synthetic Group",
                CategoryPlacement.ROOT, CategoryLifecycle.CREATED, 1, false));
        assertThat(Category.createRoot(id, CategoryLabel.prepare("Other label")).reference().publicReference()).isEqualTo(ID);
    }

    @Test
    void rejectsNoncanonicalWrongVersionWrongVariantAndNilIdentities() {
        for (String invalid : new String[]{null, ID.toUpperCase(java.util.Locale.ROOT), " " + ID,
                "87654321-abcd-1123-8123-0123456789ab", "87654321-abcd-4123-c123-0123456789ab",
                new UUID(0, 0).toString()}) {
            assertThatIllegalArgumentException().isThrownBy(() -> CategoryId.parse(invalid));
        }
    }

    @Test
    void normalizesCanonicalEquivalenceAsciiSpacesAndCase() {
        var prepared = CategoryLabel.prepare("  CAFE\u0301   &  Co.  ");
        assertThat(prepared.display()).isEqualTo("CAFÉ & Co.");
        assertThat(prepared.comparisonKey()).isEqualTo(CategoryLabel.prepare("café & co.").comparisonKey());
        assertThat(CategoryLabel.prepare("İ").comparisonKey()).isEqualTo("i\u0307");
    }

    @Test
    void preservesAccentsAndCompatibilityDistinctions() {
        assertThat(CategoryLabel.prepare("é").comparisonKey()).isNotEqualTo(CategoryLabel.prepare("e").comparisonKey());
        assertThat(CategoryLabel.prepare("Ｆ").comparisonKey()).isNotEqualTo(CategoryLabel.prepare("f").comparisonKey());
        assertThat(CategoryLabel.prepare("Ⅷ").display()).isEqualTo("Ⅷ");
        assertThat(CategoryLabel.prepare("²").display()).isEqualTo("²");
    }

    @Test
    void rejectsUnsupportedCharactersMalformedScalarsAndLabelsWithoutLettersOrNumbers() {
        for (String invalid : new String[]{null, "", "   ", " + ⚙ ", "\u0301", "a\t", "a\n", "a\u00a0b",
                "a\u200db", "a\ue000", "a\ud800", "a\udc00", "a\u2028b", "a\u0378"}) {
            assertThatIllegalArgumentException().isThrownBy(() -> CategoryLabel.prepare(invalid));
        }
    }

    @Test
    void boundsRawUtf8BeforeNormalizationAndCountsPreparedScalars() {
        String supplementaryLetter = "\ud801\udc00";
        assertThat(CategoryLabel.prepare(supplementaryLetter.repeat(80)).display()).hasSize(160);
        assertThatIllegalArgumentException().isThrownBy(() -> CategoryLabel.prepare(" " + supplementaryLetter.repeat(80)));
        assertThat(CategoryLabel.prepare(" ".repeat(319) + "A").display()).isEqualTo("A");
        assertThatIllegalArgumentException().isThrownBy(() -> CategoryLabel.prepare(" ".repeat(320) + "A"));
        assertThatIllegalArgumentException().isThrownBy(() -> CategoryLabel.prepare("a".repeat(81)));
    }
}

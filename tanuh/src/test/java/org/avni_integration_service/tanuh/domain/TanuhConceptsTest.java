package org.avni_integration_service.tanuh.domain;

import org.avni_integration_service.tanuh.domain.TanuhConcepts.Mapping;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.avni_integration_service.tanuh.domain.TanuhConcepts.Concept.*;
import static org.junit.jupiter.api.Assertions.*;

public class TanuhConceptsTest {
    @Test
    public void theBundleMapsEveryConceptTheJobUses() {
        TanuhConcepts concepts = TanuhConceptsFixture.defaults();
        for (TanuhConcepts.Concept concept : TanuhConcepts.Concept.values())
            assertNotNull(concepts.name(concept), concept.key());
        assertEquals(TanuhConcepts.Concept.values().length, TanuhConceptsFixture.bundleRows().size());
    }

    @Test
    public void anEditedRowIsTheNameRead() {
        TanuhConcepts concepts = TanuhConceptsFixture.editedBy(rows -> replace(rows, "qc_pass", "DQ Pass"));
        assertEquals("DQ Pass", concepts.name(QC_PASS));
        assertEquals("QC Fail", concepts.name(QC_FAIL));
        assertEquals("QC Pass", TanuhConceptsFixture.defaults().name(QC_PASS));
    }

    @Test
    public void rowsTheJobCannotTrustAreRefusedWithEveryFaultNamed() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> TanuhConceptsFixture.editedBy(rows -> {
            rows.removeIf(row -> row.key().equals("qc_status") || row.key().equals("areca_nut"));
            rows.add(new Mapping("qc_statsu", "QC status"));
            rows.add(new Mapping("oral_screening", "Oral Screening"));
            replace(rows, "legacy_photo", "Photo image");
            replace(rows, "oral_image", "Photo %d");
            rows.add(new Mapping("alcohol", " "));
            return rows;
        }));
        String message = e.getMessage();
        for (String fault : List.of(
                "'qc_statsu' is not a key the job uses",
                "'oral_screening' is given twice",
                "'legacy_photo' must hold the photo number as %d",
                "'oral_image' must not hold the photo number as %d",
                "'alcohol' has no Avni name",
                "no row for areca_nut, qc_status"))
            assertTrue(message.contains(fault), fault + " not in: " + message);
        assertTrue(message.startsWith("Tanuh mapping: "), message);
    }

    // An organisation without the Breast Cancer Screening's rows, such as production before it takes them up, still
    // loads, and its breast cancer screenings are left alone.
    @Test
    public void theBreastCancerScreeningRowsAreAllOrNone() {
        TanuhConcepts withoutBreastCancerScreening = TanuhConceptsFixture.editedBy(rows -> {
            rows.removeIf(row -> TanuhConcepts.BREAST_CANCER_SCREENING_CONCEPTS.stream().anyMatch(concept -> concept.key().equals(row.key())));
            return rows;
        });
        assertFalse(withoutBreastCancerScreening.hasBreastCancerScreening());
        assertEquals("QC Pass", withoutBreastCancerScreening.name(QC_PASS));
        assertTrue(TanuhConceptsFixture.defaults().hasBreastCancerScreening());

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> TanuhConceptsFixture.editedBy(rows -> {
            rows.removeIf(row -> row.key().equals("high_risk") || row.key().equals("breast_cancer_screening_height"));
            return rows;
        }));
        assertTrue(e.getMessage().contains("no row for breast_cancer_screening_height, high_risk"), e.getMessage());
    }

    // An organisation without the diabetes screenings' rows, such as Tanuh UAT between this build's deploy and its
    // bundle import, still loads, and its diabetes screenings are left alone.
    @Test
    public void theDiabetesScreeningRowsAreAllOrNone() {
        TanuhConcepts withoutDiabetesScreening = TanuhConceptsFixture.editedBy(rows -> {
            rows.removeIf(row -> TanuhConcepts.DIABETES_SCREENING_CONCEPTS.stream().anyMatch(concept -> concept.key().equals(row.key())));
            return rows;
        });
        assertFalse(withoutDiabetesScreening.hasDiabetesScreening());
        assertEquals("QC Pass", withoutDiabetesScreening.name(QC_PASS));
        assertTrue(TanuhConceptsFixture.defaults().hasDiabetesScreening());

        // Named in the order the job declares them, which here is not alphabetical.
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> TanuhConceptsFixture.editedBy(rows -> {
            rows.removeIf(row -> row.key().equals("blood_glucose_capture_method") || row.key().equals("diabetes_screening_bmi"));
            return rows;
        }));
        assertTrue(e.getMessage().contains("no row for diabetes_screening_bmi, blood_glucose_capture_method"), e.getMessage());
    }

    @Test
    public void breastRowsWithoutDiabetesRowsLoad() {
        TanuhConcepts concepts = TanuhConceptsFixture.editedBy(rows -> {
            rows.removeIf(row -> TanuhConcepts.DIABETES_SCREENING_CONCEPTS.stream().anyMatch(concept -> concept.key().equals(row.key())));
            return rows;
        });
        assertTrue(concepts.hasBreastCancerScreening());
        assertFalse(concepts.hasDiabetesScreening());
    }

    @Test
    public void diabetesRowsWithoutBreastRowsLoad() {
        TanuhConcepts concepts = TanuhConceptsFixture.editedBy(rows -> {
            rows.removeIf(row -> TanuhConcepts.BREAST_CANCER_SCREENING_CONCEPTS.stream().anyMatch(concept -> concept.key().equals(row.key())));
            return rows;
        });
        assertFalse(concepts.hasBreastCancerScreening());
        assertTrue(concepts.hasDiabetesScreening());
        assertEquals("Diabetes Screening", concepts.name(DIABETES_SCREENING));
    }

    // Tanuh production has neither set today; a refusal here would stop every production run.
    @Test
    public void neitherBreastNorDiabetesRowsLoad() {
        TanuhConcepts concepts = TanuhConceptsFixture.editedBy(rows -> {
            rows.removeIf(row -> Stream.of(TanuhConcepts.BREAST_CANCER_SCREENING_CONCEPTS, TanuhConcepts.DIABETES_SCREENING_CONCEPTS)
                    .flatMap(Set::stream).anyMatch(concept -> concept.key().equals(row.key())));
            return rows;
        });
        assertFalse(concepts.hasBreastCancerScreening());
        assertFalse(concepts.hasDiabetesScreening());
    }

    @Test
    public void noRowsAtAllIsRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> TanuhConcepts.from(List.of()));
        assertTrue(e.getMessage().contains("no row for yes, no, suspicious, non_suspicious, non_suspicious_legacy, oral_screening"), e.getMessage());
    }

    // A legacy name is formatted with each photo's number at runtime, so a name that would not format is refused here.
    @Test
    public void aLegacyNameThatWouldNotFormatIsRefusedAtLoad() {
        for (String name : List.of("Photo %d (100%)", "Photo %d of %d", "Photo %s")) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> TanuhConceptsFixture.editedBy(rows -> replace(rows, "legacy_photo", name)), name);
            assertTrue(e.getMessage().contains("'legacy_photo' must hold the photo number as"), name + ": " + e.getMessage());
        }
    }

    @Test
    public void aLegacyNameWithALiteralPercentFormats() {
        TanuhConcepts concepts = TanuhConceptsFixture.editedBy(rows -> replace(rows, "legacy_photo", "Photo %d (100%%)"));
        assertEquals("Photo 3 (100%)", concepts.name(TanuhConcepts.Concept.LEGACY_PHOTO, 3));
    }

    static List<Mapping> replace(List<Mapping> rows, String key, String name) {
        List<Mapping> result = new ArrayList<>();
        for (Mapping row : rows) result.add(row.key().equals(key) ? new Mapping(key, name) : row);
        rows.clear();
        rows.addAll(result);
        return rows;
    }
}

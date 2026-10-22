package vn.edu.hcmue.nckh.user;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NameNormalizerTest {

    private NameNormalizer normalizer;

    @BeforeEach
    void setUp() {
        normalizer = new NameNormalizer();
    }

    @Test
    void isMatch_ExactMatch_True() {
        assertTrue(normalizer.isMatch("Phan Quốc An", "PHAN QUOC AN"));
    }

    @Test
    void isMatch_PermutedOrder_True() {
        assertTrue(normalizer.isMatch("Phan Quốc An", "AN PHAN QUOC"));
    }

    @Test
    void isMatch_WithLetterD_True() {
        assertTrue(normalizer.isMatch("Đặng Tuấn Kiệt", "DANG TUAN KIET"));
    }

    @Test
    void isMatch_MismatchName_False() {
        assertFalse(normalizer.isMatch("Phan Quốc An", "TRAN THI B"));
    }
}

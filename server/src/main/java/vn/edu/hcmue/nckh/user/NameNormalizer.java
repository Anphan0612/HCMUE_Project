package vn.edu.hcmue.nckh.user;

import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.regex.Pattern;

@Component
public class NameNormalizer {

    private static final Pattern DIACRITICS_PATTERN = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");

    public String normalize(String input) {
        if (input == null || input.isBlank()) {
            return "";
        }
        String nfd = Normalizer.normalize(input, Normalizer.Form.NFD);
        String noMarks = DIACRITICS_PATTERN.matcher(nfd).replaceAll("");
        return noMarks
                .replace("đ", "d")
                .replace("Đ", "D")
                .toUpperCase()
                .replaceAll("[^A-Z\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    public boolean isMatch(String nameA, String nameB) {
        String normA = normalize(nameA);
        String normB = normalize(nameB);

        if (normA.isEmpty() || normB.isEmpty()) {
            return false;
        }

        if (normA.equals(normB)) {
            return true;
        }

        // So khớp hoán vị Họ - Tên (ví dụ: PHAN QUOC AN vs AN PHAN QUOC)
        String[] tokensA = normA.split(" ");
        String[] tokensB = normB.split(" ");

        Arrays.sort(tokensA);
        Arrays.sort(tokensB);

        return Arrays.equals(tokensA, tokensB);
    }
}

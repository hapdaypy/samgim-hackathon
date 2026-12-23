package com.samgim.chat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class VideoFormatTest {
    private static final String EBML_ID = "\u001A\u0045\u00DF\u00A3";

    @ParameterizedTest
    @CsvSource({"isom", "iso2", "iso9", "mp41", "mp42", "avc1", "'M4V '", "M4VH", "M4VP", "MSNV", "dash", "cmfc",
        "'f4v '"})
    void acceptsMp4MajorBrands(String brand) {
        assertThat(VideoFormat.detect(ftyp(brand))).contains("video/mp4");
    }

    @ParameterizedTest
    @ValueSource(strings = {"moov", "mdat", "wide"})
    void acceptsQuickTimeWithoutFtyp(String atom) {
        assertThat(VideoFormat.detect(bytes("\0\0\0\u0008" + atom))).contains("video/quicktime");
    }

    @ParameterizedTest
    @ValueSource(strings = {"qt  "})
    void acceptsQuickTimeBrand(String brand) {
        assertThat(VideoFormat.detect(ftyp(brand))).contains("video/quicktime");
    }

    @ParameterizedTest
    @ValueSource(strings = {"XAVC", "3gp4"})
    void acceptsMp4CompatibleBrandOfAnotherMajorBrand(String brand) {
        assertThat(VideoFormat.detect(ftyp(brand, "zzzz", "mp42"))).contains("video/mp4");
        assertThat(VideoFormat.detect(ftyp(brand, "zzzz"))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1", "avif", "avis", "M4A ",
        "M4B ", "M4P ", "crx "})
    void rejectsImageAndAudioBrandsEvenWithAnMp4CompatibleBrand(String brand) {
        assertThat(VideoFormat.detect(ftyp(brand, "isom", "mp42"))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"webm"})
    void acceptsWebm(String docType) {
        assertThat(VideoFormat.detect(webm(docType))).contains("video/webm");
    }

    @ParameterizedTest
    @ValueSource(strings = {"matroska", "webmx", "web"})
    void rejectsOtherEbmlDocTypes(String docType) {
        assertThat(VideoFormat.detect(webm(docType))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "이것은 영상이 아닌 글입니다.", "\0\0\0\u0018", "ftyp", "\0\0\0\u0018ftyp",
        "\u001A\u0045\u00DF\u00A3", "\u001A\u0045\u00DF\u00A3\u00FF\u0042\u0082\u00FF"})
    void rejectsEverythingElse(String content) {
        assertThat(VideoFormat.detect(bytes(content))).isEmpty();
    }

    /** 대표 브랜드, 부 버전, 호환 브랜드 순서의 ftyp 상자. */
    private static byte[] ftyp(String major, String... compatible) {
        int size = 16 + compatible.length * 4;
        return bytes("\0\0\0" + (char) size + "ftyp" + major + "\0\0\0\0" + String.join("", compatible));
    }

    private static byte[] webm(String docType) {
        // EBML 헤더: EBMLVersion 요소 다음에 DocType 요소
        String elements = "\u0042\u0086\u0081\u0001\u0042\u0082" + (char) (0x80 | docType.length()) + docType;
        return bytes(EBML_ID + (char) (0x80 | elements.length()) + elements);
    }

    private static byte[] bytes(String value) {
        boolean latin = value.chars().allMatch(point -> point < 256);
        return value.getBytes(latin ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_8);
    }
}

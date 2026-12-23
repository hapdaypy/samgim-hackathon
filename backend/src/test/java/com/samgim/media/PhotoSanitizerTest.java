package com.samgim.media;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;

import com.samgim.common.ApiException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PhotoSanitizerTest {
    @Test
    void removesJpegMetadataButKeepsOrientation() throws IOException {
        byte[] original = image("jpg");
        // 메타데이터는 실제 파일처럼 APP0(JFIF) 뒤에 넣는다.
        int headerEnd = 4 + ByteBuffer.wrap(original, 4, 2).getShort();
        byte[] header = Arrays.copyOf(original, headerEnd);
        byte[] rest = Arrays.copyOfRange(original, headerEnd, original.length);
        for (ByteOrder order : new ByteOrder[] {ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN}) {
            byte[] withMetadata = concat(header,
                    segment(0xE1, exif(order, 6, "SECRET-GPS")),
                    segment(0xE1, text("http://ns.adobe.com/xap/1.0/\0SECRET-XMP")),
                    segment(0xE2, text("MPF\0SECRET-MPF")),
                    segment(0xE2, text("ICC_PROFILE\0\1\1KEEP-ICC")),
                    segment(0xED, text("SECRET-IPTC")),
                    segment(0xFE, text("SECRET-COMMENT")),
                    rest);

            var photo = PhotoSanitizer.sanitize(withMetadata);

            assertThat(photo.extension()).isEqualTo("jpg");
            assertThat(latin(photo.bytes())).doesNotContain("SECRET").contains("KEEP-ICC", "Exif\0\0");
            // SOI, APP0(JFIF), 회전 태그 하나만 든 APP1 순서다.
            assertThat(Arrays.copyOf(photo.bytes(), headerEnd)).isEqualTo(header);
            assertThat(Arrays.copyOfRange(photo.bytes(), headerEnd, headerEnd + 36))
                    .isEqualTo(segment(0xE1, exif(ByteOrder.BIG_ENDIAN, 6, "")));
        }

        var upright = PhotoSanitizer.sanitize(concat(header,
                segment(0xE1, exif(ByteOrder.BIG_ENDIAN, 1, "SECRET-GPS")),
                segment(0xE1, text("Exif\0\0broken")),
                rest));
        assertThat(upright.bytes()).isEqualTo(PhotoSanitizer.sanitize(original).bytes());
        assertThat(latin(upright.bytes())).doesNotContain("Exif");
        assertSamePixels(upright.bytes(), original);
    }

    @Test
    void keepsProgressiveJpegScansAndDropsTrailingData() throws IOException {
        byte[] original = progressiveJpeg();
        assertThat(scanCount(original)).isGreaterThan(1);

        var photo = PhotoSanitizer.sanitize(concat(original, text("SECRET-TRAILER")));

        assertThat(scanCount(photo.bytes())).isEqualTo(scanCount(original));
        assertThat(latin(photo.bytes())).doesNotContain("SECRET");
        assertThat(photo.bytes()).endsWith((byte) 0xFF, (byte) 0xD9);
        assertSamePixels(photo.bytes(), original);
    }

    @Test
    void removesPngTextAndExif() throws IOException {
        byte[] original = image("png");
        int afterHeader = 8 + 25;
        byte[] withMetadata = concat(Arrays.copyOf(original, afterHeader),
                pngChunk("tEXt", "Comment\0SECRET-TEXT"),
                pngChunk("iTXt", "XML:com.adobe.xmp\0SECRET-XMP"),
                pngChunk("eXIf", "SECRET-GPS"),
                pngChunk("tIME", "SECRET1"),
                Arrays.copyOfRange(original, afterHeader, original.length),
                text("SECRET-TRAILER"));

        var photo = PhotoSanitizer.sanitize(withMetadata);

        assertThat(photo.extension()).isEqualTo("png");
        assertThat(latin(photo.bytes())).doesNotContain("SECRET", "tEXt", "eXIf");
        assertSamePixels(photo.bytes(), original);
    }

    @Test
    void removesWebpExifAndXmp() {
        byte[] flags = {0x3C, 0, 0, 0, 1, 0, 0, 1, 0, 0};
        byte[] frameHeader = new byte[16];
        byte[] input = webp(
                webpChunk("VP8X", flags),
                webpChunk("ICCP", text("KEEP-ICC")),
                webpChunk("ANMF", concat(frameHeader, webpChunk("VP8 ", text("KEEP-FRAME")),
                        webpChunk("JUNK", text("SECRET-FRAME")))),
                webpChunk("VP8 ", text("KEEP-IMAGE!")),
                webpChunk("EXIF", text("SECRET-GPS")),
                webpChunk("XMP ", text("SECRET-XMP")),
                webpChunk("ABCD", text("SECRET-UNKNOWN")));

        var photo = PhotoSanitizer.sanitize(concat(input, text("SECRET-TRAILER")));

        byte[] cleared = flags.clone();
        cleared[0] = 0x30;
        assertThat(photo.extension()).isEqualTo("webp");
        assertThat(photo.bytes()).isEqualTo(webp(
                webpChunk("VP8X", cleared),
                webpChunk("ICCP", text("KEEP-ICC")),
                webpChunk("ANMF", concat(frameHeader, webpChunk("VP8 ", text("KEEP-FRAME")))),
                webpChunk("VP8 ", text("KEEP-IMAGE!"))));
    }

    @Test
    void rejectsNonImagesAndTruncatedFiles() throws IOException {
        byte[] jpeg = image("jpg");
        byte[] png = image("png");
        byte[] webp = webp(webpChunk("VP8L", text("pixels")));
        assertRejected(text("이미지가 아닌 텍스트"));
        assertRejected(image("gif"));
        assertRejected(new byte[0]);

        assertRejected(Arrays.copyOf(jpeg, 3));
        assertRejected(Arrays.copyOf(png, 8));
        assertRejected(Arrays.copyOf(webp, 12));
        for (byte[] valid : new byte[][] {jpeg, png, webp}) {
            for (int length = 0; length < valid.length; length++) {
                assertRejected(Arrays.copyOf(valid, length));
            }
        }

        // 길이 칸이 파일보다 큰 파일
        assertRejected(concat(Arrays.copyOf(jpeg, 2), new byte[] {(byte) 0xFF, (byte) 0xE0, -1, -1, 0, 0}));
        byte[] longPng = png.clone();
        ByteBuffer.wrap(longPng).putInt(8, Integer.MAX_VALUE);
        assertRejected(longPng);
        byte[] longWebp = webp.clone();
        ByteBuffer.wrap(longWebp).order(ByteOrder.LITTLE_ENDIAN).putInt(16, -1);
        assertRejected(longWebp);

        assertRejected(webp(webpChunk("EXIF", text("only"))));
        assertRejected(concat(Arrays.copyOf(png, 8), pngChunk("IEND", "")));
    }

    private static void assertRejected(byte[] bytes) {
        assertThatThrownBy(() -> PhotoSanitizer.sanitize(bytes))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo("INVALID_INPUT");
                    assertThat(exception.getFieldErrors().getFirst().field()).isEqualTo("file");
                });
    }

    private static BufferedImage source() {
        var image = new BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < image.getWidth(); x++) {
            for (int y = 0; y < image.getHeight(); y++) {
                image.setRGB(x, y, (x * 4) << 16 | (y * 5) << 8 | (x * y) % 256);
            }
        }
        return image;
    }

    private static byte[] image(String format) throws IOException {
        var out = new ByteArrayOutputStream();
        assertThat(ImageIO.write(source(), format, out)).isTrue();
        return out.toByteArray();
    }

    private static byte[] progressiveJpeg() throws IOException {
        var writer = ImageIO.getImageWritersByFormatName("jpg").next();
        var out = new ByteArrayOutputStream();
        try (var stream = ImageIO.createImageOutputStream(out)) {
            var parameters = writer.getDefaultWriteParam();
            parameters.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
            writer.setOutput(stream);
            writer.write(null, new IIOImage(source(), null, null), parameters);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    private static int scanCount(byte[] jpeg) {
        int count = 0;
        for (int index = 0; index < jpeg.length - 1; index++) {
            if (jpeg[index] == (byte) 0xFF && jpeg[index + 1] == (byte) 0xDA) {
                count++;
            }
        }
        return count;
    }

    private static void assertSamePixels(byte[] actual, byte[] expected) throws IOException {
        var actualImage = ImageIO.read(new ByteArrayInputStream(actual));
        var expectedImage = ImageIO.read(new ByteArrayInputStream(expected));
        assertThat(actualImage).isNotNull();
        assertThat(pixels(actualImage)).isEqualTo(pixels(expectedImage));
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    private static byte[] exif(ByteOrder order, int orientation, String extra) {
        var tiff = ByteBuffer.allocate(26).order(order)
                .put(text(order == ByteOrder.BIG_ENDIAN ? "MM" : "II")).putShort((short) 42).putInt(8)
                .putShort((short) 1)
                .putShort((short) 0x0112).putShort((short) 3).putInt(1)
                .putShort((short) orientation).putShort((short) 0)
                .putInt(0);
        return concat(text("Exif\0\0"), tiff.array(), text(extra));
    }

    private static byte[] segment(int marker, byte[] payload) {
        return ByteBuffer.allocate(payload.length + 4)
                .put((byte) 0xFF).put((byte) marker).putShort((short) (payload.length + 2)).put(payload)
                .array();
    }

    private static byte[] pngChunk(String type, String data) {
        byte[] body = concat(text(type), text(data));
        var crc = new CRC32();
        crc.update(body);
        return ByteBuffer.allocate(body.length + 8)
                .putInt(body.length - 4).put(body).putInt((int) crc.getValue())
                .array();
    }

    private static byte[] webpChunk(String type, byte[] data) {
        return ByteBuffer.allocate(8 + data.length + data.length % 2).order(ByteOrder.LITTLE_ENDIAN)
                .put(text(type)).putInt(data.length).put(data)
                .array();
    }

    private static byte[] webp(byte[]... chunks) {
        return webpChunk("RIFF", concat(text("WEBP"), concat(chunks)));
    }

    private static byte[] text(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static String latin(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static byte[] concat(byte[]... parts) {
        var out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }
}

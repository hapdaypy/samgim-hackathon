package com.samgim.chat;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;

/** 파일 이름이나 요청의 형식 표시는 믿지 않고 앞부분의 내용으로만 판별한다. */
final class VideoFormat {
    static final int HEAD_LENGTH = 4096;
    private static final byte[] EBML = {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3};
    private static final long DOC_TYPE = 0x4282;
    private static final Set<String> QUICKTIME_ATOMS = Set.of("moov", "mdat", "wide");
    private static final Set<String> NOT_VIDEO_BRANDS = Set.of("heic", "heix", "hevc", "hevx", "heim", "heis",
            "mif1", "msf1", "avif", "avis", "M4A ", "M4B ", "M4P ", "crx ");
    private static final Set<String> MP4_BRANDS = Set.of("isom", "iso2", "iso3", "iso4", "iso5", "iso6", "iso7",
            "iso8", "iso9", "mp41", "mp42", "avc1", "M4V ", "M4VH", "M4VP", "MSNV", "dash", "cmfc", "f4v ");

    private VideoFormat() {}

    static Optional<String> detect(byte[] head) {
        if (head.length >= EBML.length && Arrays.equals(head, 0, EBML.length, EBML, 0, EBML.length)) {
            return isWebm(head) ? Optional.of("video/webm") : Optional.empty();
        }
        if (head.length < 8) {
            return Optional.empty();
        }
        String type = text(head, 4);
        if (QUICKTIME_ATOMS.contains(type)) {
            return Optional.of("video/quicktime");
        }
        if (!type.equals("ftyp") || head.length < 12) {
            return Optional.empty();
        }
        String major = text(head, 8);
        if (major.equals("qt  ")) {
            return Optional.of("video/quicktime");
        }
        if (NOT_VIDEO_BRANDS.contains(major)) {
            return Optional.empty();
        }
        return MP4_BRANDS.contains(major) || hasCompatibleMp4Brand(head)
                ? Optional.of("video/mp4") : Optional.empty();
    }

    private static boolean hasCompatibleMp4Brand(byte[] head) {
        long boxSize = Integer.toUnsignedLong(ByteBuffer.wrap(head, 0, 4).getInt());
        int end = (int) Math.min(boxSize, head.length);
        for (int position = 16; position + 4 <= end; position += 4) {
            if (MP4_BRANDS.contains(text(head, position))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isWebm(byte[] head) {
        var buffer = ByteBuffer.wrap(head, EBML.length, head.length - EBML.length);
        long headerSize = number(buffer, false);
        if (headerSize < 0) {
            return false;
        }
        buffer.limit((int) Math.min(buffer.limit(), buffer.position() + headerSize));
        while (buffer.hasRemaining()) {
            long id = number(buffer, true);
            long size = number(buffer, false);
            if (id < 0 || size < 0 || size > buffer.remaining()) {
                return false;
            }
            if (id == DOC_TYPE) {
                var value = new String(head, buffer.position(), (int) size, StandardCharsets.ISO_8859_1);
                return value.equals("webm");
            }
            buffer.position(buffer.position() + (int) size);
        }
        return false;
    }

    /** EBML의 가변 길이 정수. ID는 길이 표시 비트를 남기고 크기는 뺀다. 읽을 수 없으면 -1이다. */
    private static long number(ByteBuffer buffer, boolean keepMarker) {
        if (!buffer.hasRemaining()) {
            return -1;
        }
        int first = buffer.get() & 0xFF;
        int length = Integer.numberOfLeadingZeros(first) - 23;
        if (length > 8 || length - 1 > buffer.remaining()) {
            return -1;
        }
        long value = keepMarker ? first : first & (0xFF >> length);
        for (int index = 1; index < length; index++) {
            value = value << 8 | buffer.get() & 0xFF;
        }
        return value;
    }

    private static String text(byte[] bytes, int position) {
        return new String(bytes, position, 4, StandardCharsets.ISO_8859_1);
    }
}

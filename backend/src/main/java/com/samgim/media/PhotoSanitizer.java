package com.samgim.media;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import com.samgim.common.ApiException;
import com.samgim.common.InvalidInput;

public final class PhotoSanitizer {
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final Set<String> PNG_CHUNKS = Set.of("IHDR", "PLTE", "IDAT", "IEND", "tRNS", "gAMA", "cHRM",
            "sRGB", "iCCP", "sBIT", "bKGD", "pHYs", "acTL", "fcTL", "fdAT");
    private static final Set<String> WEBP_CHUNKS = Set.of("VP8X", "VP8 ", "VP8L", "ALPH", "ANIM", "ANMF", "ICCP");
    private static final Set<String> WEBP_FRAME_CHUNKS = Set.of("VP8 ", "VP8L", "ALPH");
    private static final int ANMF_HEADER_LENGTH = 16;

    private PhotoSanitizer() {}

    public static Photo sanitize(byte[] bytes) {
        if (startsWith(bytes, 0, new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF})) {
            return new Photo("jpg", jpeg(bytes));
        }
        if (startsWith(bytes, 0, PNG_SIGNATURE)) {
            return new Photo("png", png(bytes));
        }
        if (startsWith(bytes, 0, ascii("RIFF")) && startsWith(bytes, 8, ascii("WEBP"))) {
            return new Photo("webp", webp(bytes));
        }
        throw invalid();
    }

    private static byte[] jpeg(byte[] bytes) {
        List<byte[]> kept = new ArrayList<>();
        int leadingApp0 = 0;
        int orientation = 1;
        boolean frame = false;
        boolean scan = false;
        int position = 2;
        while (true) {
            require(position < bytes.length && unsigned(bytes, position) == 0xFF);
            while (position < bytes.length && unsigned(bytes, position) == 0xFF) {
                position++;
            }
            require(position < bytes.length);
            int marker = unsigned(bytes, position++);
            if (marker == 0xD9) {
                break;
            }
            if (marker == 0x01) {
                continue;
            }
            require(marker != 0x00 && (marker < 0xD0 || marker > 0xD8));
            require(bytes.length - position >= 2);
            int length = unsigned(bytes, position) << 8 | unsigned(bytes, position + 1);
            require(length >= 2 && length <= bytes.length - position);
            int payload = position + 2;
            int end = position + length;

            boolean keep;
            if (marker >= 0xE0 && marker <= 0xEF) {
                if (marker == 0xE1 && orientation == 1 && startsWith(bytes, payload, ascii("Exif\0\0"))) {
                    orientation = orientation(Arrays.copyOfRange(bytes, Math.min(payload + 6, end), end));
                }
                keep = marker == 0xE0 || marker == 0xEE
                        || marker == 0xE2 && startsWith(bytes, payload, ascii("ICC_PROFILE\0"));
            } else {
                // SOF, DHT, DAC와 SOS, DQT, DNL, DRI만 그림을 푸는 데 필요하다.
                keep = marker >= 0xC0 && marker <= 0xCF && marker != 0xC8 || marker >= 0xDA && marker <= 0xDD;
                frame |= marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
            }
            if (marker == 0xDA) {
                scan = true;
                end = entropyEnd(bytes, end);
            }
            if (keep) {
                var segment = new byte[2 + end - position];
                segment[0] = (byte) 0xFF;
                segment[1] = (byte) marker;
                System.arraycopy(bytes, position, segment, 2, end - position);
                if (marker == 0xE0 && kept.size() == leadingApp0) {
                    leadingApp0++;
                }
                kept.add(segment);
            }
            position = end;
        }
        require(frame && scan);

        if (orientation != 1) {
            kept.add(leadingApp0, orientationSegment(orientation));
        }
        var out = new ByteArrayOutputStream(bytes.length);
        out.write(0xFF);
        out.write(0xD8);
        kept.forEach(out::writeBytes);
        out.write(0xFF);
        out.write(0xD9);
        return out.toByteArray();
    }

    /** 압축 데이터 다음에 오는 표식의 위치. 0xFF00과 재시작 표식은 압축 데이터의 일부다. */
    private static int entropyEnd(byte[] bytes, int position) {
        for (int index = position; index < bytes.length - 1; index++) {
            if (unsigned(bytes, index) != 0xFF) {
                continue;
            }
            int next = unsigned(bytes, index + 1);
            if (next != 0x00 && next != 0xFF && (next < 0xD0 || next > 0xD7)) {
                return index;
            }
        }
        throw invalid();
    }

    /** EXIF를 읽지 못하면 회전이 없는 것(1)으로 본다. */
    private static int orientation(byte[] tiff) {
        if (tiff.length < 8 || tiff[0] != tiff[1] || tiff[0] != 'I' && tiff[0] != 'M') {
            return 1;
        }
        var buffer = ByteBuffer.wrap(tiff).order(tiff[0] == 'I' ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        long directory = Integer.toUnsignedLong(buffer.getInt(4));
        if (buffer.getShort(2) != 42 || directory > tiff.length - 2) {
            return 1;
        }
        int count = Short.toUnsignedInt(buffer.getShort((int) directory));
        for (int index = 0; index < count; index++) {
            long entry = directory + 2 + 12L * index;
            if (entry > tiff.length - 12) {
                return 1;
            }
            int offset = (int) entry;
            if (buffer.getShort(offset) == 0x0112) {
                int type = buffer.getShort(offset + 2);
                long value = type == 3 ? Short.toUnsignedInt(buffer.getShort(offset + 8))
                        : type == 4 ? Integer.toUnsignedLong(buffer.getInt(offset + 8)) : 1;
                return value >= 2 && value <= 8 ? (int) value : 1;
            }
        }
        return 1;
    }

    private static byte[] orientationSegment(int orientation) {
        return ByteBuffer.allocate(36)
                .putShort((short) 0xFFE1).putShort((short) 34)
                .put(ascii("Exif\0\0"))
                .put(ascii("MM")).putShort((short) 42).putInt(8)
                .putShort((short) 1)
                .putShort((short) 0x0112).putShort((short) 3).putInt(1)
                .putShort((short) orientation).putShort((short) 0)
                .putInt(0)
                .array();
    }

    private static byte[] png(byte[] bytes) {
        var out = new ByteArrayOutputStream(bytes.length);
        out.writeBytes(PNG_SIGNATURE);
        int position = PNG_SIGNATURE.length;
        boolean data = false;
        String type = "";
        while (!type.equals("IEND")) {
            require(bytes.length - position >= 12);
            long length = Integer.toUnsignedLong(ByteBuffer.wrap(bytes, position, 4).getInt());
            require(length <= bytes.length - position - 12);
            type = new String(bytes, position + 4, 4, StandardCharsets.ISO_8859_1);
            require(position > PNG_SIGNATURE.length || type.equals("IHDR"));
            data |= type.equals("IDAT");
            int size = (int) length + 12;
            if (PNG_CHUNKS.contains(type)) {
                out.write(bytes, position, size);
            }
            position += size;
        }
        require(data);
        return out.toByteArray();
    }

    private static byte[] webp(byte[] bytes) {
        require(bytes.length >= 12);
        long riffSize = Integer.toUnsignedLong(littleEndianInt(bytes, 4));
        require(riffSize >= 4 && riffSize <= bytes.length - 8);
        var body = new ByteArrayOutputStream(bytes.length);
        body.writeBytes(ascii("WEBP"));
        boolean image = false;
        for (var chunk : chunks(Arrays.copyOfRange(bytes, 12, (int) riffSize + 8))) {
            if (!WEBP_CHUNKS.contains(chunk.type())) {
                continue;
            }
            byte[] data = chunk.data();
            if (chunk.type().equals("VP8X")) {
                require(data.length == 10);
                data[0] &= ~(0x08 | 0x04);
            } else if (chunk.type().equals("ANMF")) {
                data = frame(data);
            }
            image |= Set.of("VP8 ", "VP8L", "ANMF").contains(chunk.type());
            write(body, chunk.type(), data);
        }
        require(image);
        var out = new ByteArrayOutputStream(body.size() + 8);
        write(out, "RIFF", body.toByteArray());
        return out.toByteArray();
    }

    /** 애니메이션 프레임 안에도 알 수 없는 조각이 들어갈 수 있다. */
    private static byte[] frame(byte[] data) {
        require(data.length >= ANMF_HEADER_LENGTH);
        var out = new ByteArrayOutputStream(data.length);
        out.write(data, 0, ANMF_HEADER_LENGTH);
        for (var chunk : chunks(Arrays.copyOfRange(data, ANMF_HEADER_LENGTH, data.length))) {
            if (WEBP_FRAME_CHUNKS.contains(chunk.type())) {
                write(out, chunk.type(), chunk.data());
            }
        }
        return out.toByteArray();
    }

    private static List<Chunk> chunks(byte[] bytes) {
        List<Chunk> chunks = new ArrayList<>();
        int position = 0;
        while (position < bytes.length) {
            require(bytes.length - position >= 8);
            long length = Integer.toUnsignedLong(littleEndianInt(bytes, position + 4));
            require(length + (length & 1) <= bytes.length - position - 8);
            String type = new String(bytes, position, 4, StandardCharsets.ISO_8859_1);
            int start = position + 8;
            chunks.add(new Chunk(type, Arrays.copyOfRange(bytes, start, start + (int) length)));
            position = start + (int) (length + (length & 1));
        }
        return chunks;
    }

    private static void write(ByteArrayOutputStream out, String type, byte[] data) {
        out.writeBytes(ascii(type));
        out.writeBytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(data.length).array());
        out.writeBytes(data);
        if ((data.length & 1) == 1) {
            out.write(0);
        }
    }

    private static int littleEndianInt(byte[] bytes, int position) {
        return ByteBuffer.wrap(bytes, position, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
    }

    private static boolean startsWith(byte[] bytes, int position, byte[] prefix) {
        return bytes.length - position >= prefix.length
                && Arrays.equals(bytes, position, position + prefix.length, prefix, 0, prefix.length);
    }

    private static int unsigned(byte[] bytes, int position) {
        return bytes[position] & 0xFF;
    }

    private static byte[] ascii(String value) {
        return value.getBytes(StandardCharsets.US_ASCII);
    }

    private static void require(boolean valid) {
        if (!valid) {
            throw invalid();
        }
    }

    private static ApiException invalid() {
        return InvalidInput.field("file", "JPG, PNG, WebP 사진을 올려 주세요.");
    }

    public record Photo(String extension, byte[] bytes) {}

    private record Chunk(String type, byte[] data) {}
}

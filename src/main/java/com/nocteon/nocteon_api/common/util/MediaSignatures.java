package com.nocteon.nocteon_api.common.util;

/**
 * Magic-byte checks for the two upload families the store accepts.
 *
 * <p>{@code MultipartFile.getContentType()} is a claim by the client. Before
 * this check a file named {@code .html} and sent as {@code image/png} reached
 * Cloudinary and was served from the CDN; the extension and the header both
 * lied. These predicates read the first bytes instead.
 */
public final class MediaSignatures {

    private MediaSignatures() {
    }

    public static boolean looksLikeImage(byte[] content) {
        if (content == null || content.length < 12) {
            return false;
        }
        // JPEG
        if ((content[0] & 0xFF) == 0xFF && (content[1] & 0xFF) == 0xD8
                && (content[2] & 0xFF) == 0xFF) {
            return true;
        }
        // PNG
        if ((content[0] & 0xFF) == 0x89 && content[1] == 'P'
                && content[2] == 'N' && content[3] == 'G') {
            return true;
        }
        // GIF
        if (content[0] == 'G' && content[1] == 'I' && content[2] == 'F') {
            return true;
        }
        // WEBP: RIFF....WEBP
        return content[0] == 'R' && content[1] == 'I' && content[2] == 'F' && content[3] == 'F'
                && content[8] == 'W' && content[9] == 'E' && content[10] == 'B' && content[11] == 'P';
    }

    public static boolean looksLikeVideo(byte[] content) {
        if (content == null || content.length < 12) {
            return false;
        }
        // ISO base media: MP4, MOV, 3GP — [size][ftyp]
        if (content[4] == 'f' && content[5] == 't' && content[6] == 'y' && content[7] == 'p') {
            return true;
        }
        // Matroska / WebM
        if ((content[0] & 0xFF) == 0x1A && (content[1] & 0xFF) == 0x45
                && (content[2] & 0xFF) == 0xDF && (content[3] & 0xFF) == 0xA3) {
            return true;
        }
        // AVI: RIFF....AVI
        if (content[0] == 'R' && content[1] == 'I' && content[2] == 'F' && content[3] == 'F'
                && content[8] == 'A' && content[9] == 'V' && content[10] == 'I'
                && content[11] == ' ') {
            return true;
        }
        // MPEG program / transport stream
        if ((content[0] & 0xFF) == 0x00 && (content[1] & 0xFF) == 0x00
                && (content[2] & 0xFF) == 0x01
                && ((content[3] & 0xFF) == 0xBA || (content[3] & 0xFF) == 0xB3)) {
            return true;
        }
        // FLV
        if (content[0] == 'F' && content[1] == 'L' && content[2] == 'V') {
            return true;
        }
        // Ogg
        return content[0] == 'O' && content[1] == 'g' && content[2] == 'g' && content[3] == 'S';
    }
}

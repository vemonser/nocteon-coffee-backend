package com.nocteon.nocteon_api.cloudinary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import com.cloudinary.Cloudinary;
import com.cloudinary.Uploader;
import com.nocteon.nocteon_api.cloudinary.service.CloudinaryService;
import com.nocteon.nocteon_api.common.exception.invalid.InvalidImageException;
import com.nocteon.nocteon_api.common.exception.invalid.InvalidVideoException;
import com.nocteon.nocteon_api.common.exception.upload.ImageSizeExceededException;
import com.nocteon.nocteon_api.common.exception.upload.VideoSizeExceededException;

class CloudinaryUploadValidationTest {

    private final Cloudinary cloudinary = mock(Cloudinary.class);
    private final CloudinaryService service = new CloudinaryService(cloudinary);

    @Test
    void anHtmlFileCannotPretendToBeAnImage() {
        assertThatThrownBy(() -> service.upload(
                new MockMultipartFile("file", "x.html", "image/png", "<html></html>".getBytes()),
                "products", "image"))
                .isInstanceOf(InvalidImageException.class);
    }

    @Test
    void anHtmlFileCannotPretendToBeAVideo() {
        assertThatThrownBy(() -> service.upload(
                new MockMultipartFile("file", "x.html", "video/mp4", "<html></html>".getBytes()),
                "products", "video"))
                .isInstanceOf(InvalidVideoException.class);
    }

    @Test
    void anOversizedImageIsRejectedBeforeTheCdn() {
        byte[] oversized = new byte[(5 * 1024 * 1024) + 1];
        oversized[0] = (byte) 0x89;
        oversized[1] = 'P';
        oversized[2] = 'N';
        oversized[3] = 'G';

        assertThatThrownBy(() -> service.upload(
                new MockMultipartFile("file", "big.png", "image/png", oversized),
                "products", "image"))
                .isInstanceOf(ImageSizeExceededException.class);
    }

    @Test
    void anOversizedVideoIsRejectedBeforeReadingItOrCallingTheCdn() {
        MultipartFile oversized = mock(MultipartFile.class);
        when(oversized.isEmpty()).thenReturn(false);
        when(oversized.getSize()).thenReturn((100L * 1024 * 1024) + 1);

        assertThatThrownBy(() -> service.upload(oversized, "products", "video"))
                .isInstanceOf(VideoSizeExceededException.class);

        verifyNoInteractions(cloudinary);
    }

    @Test
    void aRealPngReachesCloudinary() throws Exception {
        Uploader uploader = mock(Uploader.class);
        when(cloudinary.uploader()).thenReturn(uploader);
        when(uploader.upload(any(byte[].class), anyMap()))
                .thenReturn(Map.of("secure_url", "https://cdn.example/x.png"));

        byte[] png = new byte[] {
                (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0
        };

        String url = service.upload(
                new MockMultipartFile("file", "x.png", "image/png", png), "products", "image");

        assertThat(url).isEqualTo("https://cdn.example/x.png");
    }
}

package com.nocteon.nocteon_api.cloudinary.service;

import java.io.IOException;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import com.nocteon.nocteon_api.common.exception.image.ImageUploadException;
import com.nocteon.nocteon_api.common.exception.invalid.InvalidImageException;
import com.nocteon.nocteon_api.common.exception.invalid.InvalidVideoException;
import com.nocteon.nocteon_api.common.exception.upload.ImageSizeExceededException;
import com.nocteon.nocteon_api.common.exception.upload.VideoSizeExceededException;
import com.nocteon.nocteon_api.common.util.MediaSignatures;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class CloudinaryService {

    private static final long MAX_IMAGE_BYTES = 5L * 1024 * 1024;
    private static final long MAX_VIDEO_BYTES = 100L * 1024 * 1024;

    private final Cloudinary cloudinary;

    /**
     * Upload one file after proving it is what it claims to be.
     *
     * <p>Every caller (product media, category, farm, origin, pairing, journal,
     * avatar) funnels through here, so the size cap and the magic-byte check
     * cannot be forgotten by one of them. A file that fails the check never
     * reaches Cloudinary.
     */
    public String upload(MultipartFile file, String folder, String resourceType) {
        boolean video = "video".equalsIgnoreCase(resourceType);
        if (file == null || file.isEmpty()) {
            throw video ? new InvalidVideoException() : new InvalidImageException();
        }

        // Check the declared size before getBytes() so an oversized upload is
        // rejected without loading the whole file into heap first.
        long size = file.getSize();
        if (video) {
            if (size > MAX_VIDEO_BYTES) {
                throw new VideoSizeExceededException();
            }
        } else if (size > MAX_IMAGE_BYTES) {
            throw new ImageSizeExceededException();
        }

        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new ImageUploadException();
        }

        if (video) {
            if (content.length > MAX_VIDEO_BYTES) {
                throw new VideoSizeExceededException();
            }
            if (!MediaSignatures.looksLikeVideo(content)) {
                throw new InvalidVideoException();
            }
        } else {
            if (content.length > MAX_IMAGE_BYTES) {
                throw new ImageSizeExceededException();
            }
            if (!MediaSignatures.looksLikeImage(content)) {
                throw new InvalidImageException();
            }
        }

        try {
            Map<?, ?> result = cloudinary.uploader().upload(
                    content,
                    ObjectUtils.asMap(
                            "folder", "nocteon/" + folder,
                            "resource_type", resourceType,
                            "transformation", "q_auto,f_auto"));

            return (String) result.get("secure_url");

        } catch (IOException e) {
            log.error("Failed to upload media to Cloudinary", e);
            throw new ImageUploadException();
        }
    }

    public void delete(String mediaUrl) {
        String publicId = extractPublicId(mediaUrl);

        if (publicId == null) {
            log.warn("Skipping Cloudinary delete for non-Cloudinary URL: {}", mediaUrl);
            return;
        }

        try {
            cloudinary.uploader().destroy(publicId, ObjectUtils.emptyMap());
        } catch (IOException e) {
            log.error("Failed to delete media", e);
            throw new ImageUploadException();
        }
    }

    public static String extractPublicId(String imageUrl) {
        if (imageUrl == null || !imageUrl.contains("nocteon/")) {
            return null;
        }

        int dotIndex = imageUrl.lastIndexOf('.');
        if (dotIndex == -1) {
            return null;
        }

        String withoutExtension = imageUrl.substring(0, dotIndex);
        int nocteonIndex = withoutExtension.indexOf("nocteon/");

        return nocteonIndex == -1 ? null : withoutExtension.substring(nocteonIndex);
    }
}

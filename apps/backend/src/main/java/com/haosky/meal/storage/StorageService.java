package com.haosky.meal.storage;

import com.haosky.meal.common.ApiException;
import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.StatObjectArgs;
import java.io.InputStream;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class StorageService {
    private static final Set<String> ALLOWED = Set.of("image/jpeg", "image/png", "image/webp", "video/mp4");
    private final MinioClient minio;
    private final String bucket;
    private final String endpoint;
    public StorageService(@Value("${meal.minio.endpoint}") String endpoint, @Value("${meal.minio.access-key}") String accessKey,
                          @Value("${meal.minio.secret-key}") String secretKey, @Value("${meal.minio.bucket}") String bucket) {
        this.endpoint = endpoint; this.bucket = bucket; this.minio = MinioClient.builder().endpoint(endpoint).credentials(accessKey, secretKey).build();
    }

    public String upload(String originalName, String contentType, long size, InputStream input) {
        if (!ALLOWED.contains(contentType) || size <= 0 || size > 10 * 1024 * 1024) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILE", "仅支持 10MB 以内的 JPG、PNG、WebP 或 MP4 文件");
        String suffix = originalName != null && originalName.contains(".") ? originalName.substring(originalName.lastIndexOf('.')).toLowerCase() : "";
        String objectName = "catalog/" + UUID.randomUUID() + suffix;
        try {
            if (!minio.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) minio.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
            minio.putObject(PutObjectArgs.builder().bucket(bucket).object(objectName).stream(input, size, -1).contentType(contentType).build());
            return "/api/assets/" + objectName;
        } catch (Exception exception) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "STORAGE_UNAVAILABLE", "文件存储暂时不可用");
        }
    }

    public StoredAsset read(String objectName) {
        if (objectName == null || objectName.isBlank() || objectName.contains("..")) throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "文件不存在");
        try {
            var stat = minio.statObject(StatObjectArgs.builder().bucket(bucket).object(objectName).build());
            try (var input = minio.getObject(GetObjectArgs.builder().bucket(bucket).object(objectName).build())) {
                return new StoredAsset(input.readAllBytes(), stat.contentType());
            }
        } catch (Exception exception) {
            throw new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "文件不存在");
        }
    }

    public record StoredAsset(byte[] content, String contentType) {}
}

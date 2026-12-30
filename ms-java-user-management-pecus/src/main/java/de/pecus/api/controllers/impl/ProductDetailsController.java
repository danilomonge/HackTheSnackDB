package de.pecus.api.controllers.impl;

import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import de.pecus.api.auth.Ownership;
import de.pecus.api.services.details.Photos;
import de.pecus.api.services.details.ProductDetails;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Description and photo of a product. Everyone can see them, only the owner changes them.
 *
 * <pre>
 * GET    /product/{id}/details       {"data": {"description", "photoVersion" (null: no photo), "editable"}}
 * POST   /product/{id}/description   {"description": "..."}
 * GET    /product/{id}/photo         image/jpeg
 * GET    /product/photos             {"data": {"{id}": photoVersion, ...}}
 * POST   /product/{id}/photo-ticket  {"data": {"ticket"}}
 * PUT    /product/photo/{ticket}     the JPEG or PNG file as the request body, no login needed
 * DELETE /product/{id}/photo
 * </pre>
 */
@RestController
public class ProductDetailsController {

    /** The server has 512 MB: few uploads at once, and one photo is decoded at a time. */
    private final Semaphore uploads = new Semaphore(3);
    private final Semaphore decoding = new Semaphore(1);
    private final ProductDetails details;
    private final Ownership ownership;

    ProductDetailsController(ProductDetails details, Ownership ownership) {
        this.details = details;
        this.ownership = ownership;
    }

    @GetMapping("/product/{id}/details")
    public ResponseEntity<Map<String, Object>> find(@PathVariable long id,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        if (!details.productExists(id)) {
            return error(HttpStatus.NOT_FOUND, "Unknown product.");
        }
        ProductDetails.Details found = details.find(id);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("description", found.description());
        data.put("photoVersion", found.photoVersion());
        data.put("editable", ownership.isOwner(id, authorization));
        return ResponseEntity.ok(Map.of("data", data));
    }

    @PostMapping("/product/{id}/description")
    public ResponseEntity<Map<String, Object>> describe(@PathVariable long id, @RequestBody Map<String, Object> body) {
        ResponseEntity<Map<String, Object>> refused = refusal(id);
        if (refused != null) {
            return refused;
        }
        if (!(body.get("description") instanceof String text)) {
            return error(HttpStatus.BAD_REQUEST, "description is required.");
        }
        String description = text.replace("\u0000", "").strip();
        if (description.length() > ProductDetails.MAX_DESCRIPTION) {
            return error(HttpStatus.BAD_REQUEST,
                    "The description can have up to " + ProductDetails.MAX_DESCRIPTION + " characters.");
        }
        details.describe(id, description);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/product/{id}/photo")
    public ResponseEntity<byte[]> photo(@PathVariable long id) {
        byte[] photo = details.photo(id);
        if (photo == null) {
            return ResponseEntity.notFound().build();
        }
        // The app adds the version to the address, so a new photo is never served from a cache.
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic())
                .header("X-Content-Type-Options", "nosniff").body(photo);
    }

    @GetMapping("/product/photos")
    public Map<String, Object> photos() {
        return Map.of("data", details.photoVersions());
    }

    @PostMapping("/product/{id}/photo-ticket")
    public ResponseEntity<Map<String, Object>> ticket(@PathVariable long id) {
        ResponseEntity<Map<String, Object>> refused = refusal(id);
        if (refused != null) {
            return refused;
        }
        String ticket = details.openTicket(id);
        return ticket == null ? error(HttpStatus.SERVICE_UNAVAILABLE, "Too many uploads. Please try again later.")
                : ResponseEntity.status(HttpStatus.CREATED).body(Map.of("data", Map.of("ticket", ticket)));
    }

    @PutMapping("/product/photo/{ticket}")
    public ResponseEntity<Map<String, Object>> upload(@PathVariable String ticket, HttpServletRequest request)
            throws IOException, InterruptedException {
        Long id = details.redeem(ticket);
        if (id == null) {
            return error(HttpStatus.FORBIDDEN, "This upload is no longer allowed. Please choose the photo again.");
        }
        if (!uploads.tryAcquire()) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "Too many uploads. Please try again later.");
        }
        byte[] jpeg;
        try {
            byte[] file = request.getInputStream().readAllBytes(); // size: RequestSizeLimitFilter
            decoding.acquire();
            try {
                jpeg = Photos.shrink(file);
            } finally {
                decoding.release();
            }
        } finally {
            uploads.release();
        }
        if (jpeg == null) {
            return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Please choose a JPEG or PNG photo.");
        }
        return details.storePhoto(id, jpeg) ? ResponseEntity.noContent().build()
                : error(HttpStatus.INSUFFICIENT_STORAGE, "There is no space for more photos.");
    }

    @DeleteMapping("/product/{id}/photo")
    public ResponseEntity<Map<String, Object>> removePhoto(@PathVariable long id) {
        ResponseEntity<Map<String, Object>> refused = refusal(id);
        if (refused != null) {
            return refused;
        }
        details.removePhoto(id);
        return ResponseEntity.noContent().build();
    }

    private ResponseEntity<Map<String, Object>> refusal(long id) {
        if (!details.productExists(id)) {
            return error(HttpStatus.NOT_FOUND, "Unknown product.");
        }
        return ownership.mayChange(id) ? null : error(HttpStatus.FORBIDDEN, Ownership.MESSAGE);
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String detail) {
        return ResponseEntity.status(status).body(Map.of("detail", detail));
    }
}

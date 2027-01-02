package de.pecus.api.controllers.impl;

import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import de.pecus.api.auth.CurrentUser;
import de.pecus.api.auth.Ownership;
import de.pecus.api.services.details.Photos;
import de.pecus.api.services.details.ProductDetails;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Description and photo of a product, and who can see it. Only the owner changes them. Others see a
 * photo once a moderator approved it; a private product is hidden from them completely.
 *
 * <pre>
 * GET    /product/{id}/details       {"data": {"description", "photoVersion" (null: no photo), "editable", "private",
 *                                              "photoPending", "photoKey"}}
 * POST   /product/{id}/description   {"description": "..."}
 * POST   /product/{id}/privacy       {"private": true}
 * GET    /product/{id}/photo         image/jpeg; ?key= for a photo that is not public
 * GET    /product/photos             {"data": {"{id}": photoVersion, ...}, "keys": {"{id}": photoKey, ...}}
 * POST   /product/{id}/photo-ticket  {"data": {"ticket"}}
 * PUT    /product/photo/{ticket}     the JPEG or PNG file as the request body, no login needed
 * DELETE /product/{id}/photo
 * GET    /photos/pending             {"data": [{"productId", "name", "photoVersion", "photoKey"}]}, for moderators
 * POST   /product/{id}/photo-review  {"photoVersion": 3, "approved": true}, for moderators; false removes it
 * </pre>
 */
@RestController
public class ProductDetailsController {

    /** The server has 512 MB: few uploads at once, and one photo is decoded at a time. */
    private final Semaphore uploads = new Semaphore(3);
    private final Semaphore decoding = new Semaphore(1);
    private static final String ONLY_MODERATORS = "Only moderators review photos.";

    private final ProductDetails details;
    private final Ownership ownership;

    ProductDetailsController(ProductDetails details, Ownership ownership) {
        this.details = details;
        this.ownership = ownership;
    }

    @GetMapping("/product/{id}/details")
    public ResponseEntity<Map<String, Object>> find(@PathVariable long id) {
        if (!details.isVisible(id, CurrentUser.id())) {
            return error(HttpStatus.NOT_FOUND, "Unknown product.");
        }
        ProductDetails.Details found = details.find(id);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("description", found.description());
        boolean owner = ownership.mayChange(id);
        data.put("photoVersion", owner || found.photoPublic() ? found.photoVersion() : null);
        data.put("editable", owner);
        if (owner) {
            boolean hidden = found.photoVersion() != null && !found.photoPublic();
            data.put("private", found.isPrivate());
            data.put("photoPending", hidden && !found.isPrivate());
            data.put("photoKey", hidden ? found.photoKey() : null);
        }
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
    public ResponseEntity<byte[]> photo(@PathVariable long id, @RequestParam(required = false) String key) {
        ProductDetails.Photo photo = details.photo(id, key == null ? "" : key.replace("\u0000", ""));
        if (photo == null) {
            return ResponseEntity.notFound().build();
        }
        // The app adds the version to the address, so a new photo is never served from a cache.
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG)
                .cacheControl(photo.isPublic() ? CacheControl.maxAge(Duration.ofDays(1)).cachePublic()
                        : CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff").body(photo.jpeg());
    }

    @GetMapping("/product/photos")
    public Map<String, Object> photos() {
        Map<Long, Long> versions = new HashMap<>();
        Map<Long, String> keys = new HashMap<>();
        details.photos(CurrentUser.id(), (id, version, key) -> {
            versions.put(id, version);
            if (key != null) {
                keys.put(id, key);
            }
        });
        return Map.of("data", versions, "keys", keys);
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

    @PostMapping("/product/{id}/privacy")
    public ResponseEntity<Map<String, Object>> setPrivate(@PathVariable long id, @RequestBody Map<String, Object> body) {
        ResponseEntity<Map<String, Object>> refused = refusal(id);
        if (refused != null) {
            return refused;
        }
        if (!(body.get("private") instanceof Boolean isPrivate)) {
            return error(HttpStatus.BAD_REQUEST, "private must be true or false.");
        }
        try {
            details.setPrivate(id, isPrivate);
        } catch (DuplicateKeyException e) {
            return error(HttpStatus.CONFLICT, "There is already another public recipe with this name.");
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/photos/pending")
    public ResponseEntity<Map<String, Object>> pendingPhotos() {
        return ownership.isModerator() ? ResponseEntity.ok(Map.of("data", details.pendingPhotos()))
                : error(HttpStatus.FORBIDDEN, ONLY_MODERATORS);
    }

    @PostMapping("/product/{id}/photo-review")
    public ResponseEntity<Map<String, Object>> reviewPhoto(@PathVariable long id, @RequestBody Map<String, Object> body) {
        if (!ownership.isModerator()) {
            return error(HttpStatus.FORBIDDEN, ONLY_MODERATORS);
        }
        if (!details.isVisible(id, CurrentUser.id())) {
            return error(HttpStatus.NOT_FOUND, "Unknown product.");
        }
        if (!(body.get("photoVersion") instanceof Number version) || !(body.get("approved") instanceof Boolean approved)) {
            return error(HttpStatus.BAD_REQUEST, "photoVersion and approved are required.");
        }
        boolean done = approved ? details.approvePhoto(id, version.longValue())
                : details.rejectPhoto(id, version.longValue());
        return done ? ResponseEntity.noContent().build()
                : error(HttpStatus.CONFLICT, "The owner has changed this photo in the meantime.");
    }

    private ResponseEntity<Map<String, Object>> refusal(long id) {
        if (!details.isVisible(id, CurrentUser.id())) {
            return error(HttpStatus.NOT_FOUND, "Unknown product.");
        }
        return ownership.mayChange(id) ? null : error(HttpStatus.FORBIDDEN, Ownership.MESSAGE);
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String detail) {
        return ResponseEntity.status(status).body(Map.of("detail", detail));
    }
}

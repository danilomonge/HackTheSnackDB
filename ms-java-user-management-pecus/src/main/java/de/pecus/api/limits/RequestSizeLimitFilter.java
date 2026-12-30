package de.pecus.api.limits;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/** Refuses request bodies over the limit with 413, whether or not their length is announced. */
public class RequestSizeLimitFilter extends OncePerRequestFilter {

    private final int maxJsonBytes;
    private final int maxPhotoBytes;

    public RequestSizeLimitFilter(int maxJsonBytes, int maxPhotoBytes) {
        this.maxJsonBytes = maxJsonBytes;
        this.maxPhotoBytes = maxPhotoBytes;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean photo = "PUT".equals(request.getMethod())
                && request.getRequestURI().startsWith(request.getContextPath() + "/product/photo/");
        int maxBytes = photo ? maxPhotoBytes : maxJsonBytes;
        long announced = request.getContentLengthLong();
        if (announced > maxBytes) {
            refuse(response);
        } else if (announced >= 0) {
            chain.doFilter(request, response);
        } else {
            // Chunked: read at most one byte past the limit, then replay what was read.
            byte[] body = request.getInputStream().readNBytes(maxBytes + 1);
            if (body.length > maxBytes) {
                refuse(response);
            } else {
                chain.doFilter(new ReplayedBody(request, body), response);
            }
        }
    }

    private static void refuse(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.CONTENT_TOO_LARGE.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"detail\":\"Request body too large.\"}");
    }

    private static final class ReplayedBody extends HttpServletRequestWrapper {

        private final ServletInputStream stream;

        private ReplayedBody(HttpServletRequest request, byte[] body) {
            super(request);
            ByteArrayInputStream bytes = new ByteArrayInputStream(body);
            this.stream = new ServletInputStream() {
                @Override
                public int read() {
                    return bytes.read();
                }

                @Override
                public int read(byte[] target, int offset, int length) {
                    return bytes.read(target, offset, length);
                }

                @Override
                public boolean isFinished() {
                    return bytes.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        @Override
        public ServletInputStream getInputStream() {
            return stream;
        }

        @Override
        public BufferedReader getReader() {
            String encoding = getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(stream,
                    encoding == null ? StandardCharsets.UTF_8 : java.nio.charset.Charset.forName(encoding)));
        }
    }
}

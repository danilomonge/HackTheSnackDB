package de.pecus.api.util;

import java.util.Set;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import de.pecus.api.constant.GeneralConstants;
import de.pecus.api.exception.InvalidRequestException;

/** Turns the optional paging parameters of the list endpoints into a bounded query page. */
public final class PageRequests {

    public static final int MAX_SIZE = 500;

    private PageRequests() {
    }

    public static Pageable of(Integer page, Integer size, String orderBy, String orderType, Set<String> sortable) {
        int number = page == null ? GeneralConstants.INITIAL_PAGE : page;
        int length = size == null ? GeneralConstants.INITIAL_SIZE : Math.min(size, MAX_SIZE);
        if (number < 1 || length < 1 || (number - 1L) * length > Integer.MAX_VALUE) {
            throw new InvalidRequestException("page and size must be positive and within range");
        }
        String property = ValidatorUtil.isNullOrEmpty(orderBy) ? "id" : orderBy;
        if (!sortable.contains(property)) {
            throw new InvalidRequestException("orderBy must be one of " + sortable);
        }
        Sort.Direction direction = ValidatorUtil.isNullOrEmpty(orderType) ? Sort.Direction.ASC
                : Sort.Direction.fromOptionalString(orderType)
                        .orElseThrow(() -> new InvalidRequestException("orderType must be asc or desc"));
        return PageRequest.of(number - 1, length, Sort.by(direction, property));
    }
}

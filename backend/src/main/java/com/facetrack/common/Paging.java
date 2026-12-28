package com.facetrack.common;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;

/** Long lists: ?page=0&size=50 returns one page as a plain array; X-Total-Count says how many entries there are in all. */
public final class Paging {
    public static final int MAX_SIZE = 200;
    public static final String TOTAL = "X-Total-Count";

    private Paging() {}

    public static PageRequest of(int page, int size, Sort sort) {
        return PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, MAX_SIZE), sort);
    }

    public static <T> ResponseEntity<List<T>> response(Page<T> page) {
        return ResponseEntity.ok().header(TOTAL, String.valueOf(page.getTotalElements())).body(page.getContent());
    }
}

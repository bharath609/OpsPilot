package com.opspilot.common.pagination;

import java.util.List;

public record CursorPage<T>(List<T> items, String nextCursor) {

    public CursorPage {
        items = items == null ? List.of() : List.copyOf(items);
    }
}

package com.aistudio.production.cost;

import org.springframework.context.ApplicationContext;

/** Reads the fixed recovery deadline the way the product does, for tests of other packages. */
public final class MediaCostTestAccess {
    private MediaCostTestAccess() {}

    public static boolean expired(ApplicationContext context, long itemId) {
        return context.getBean(MediaCostMapper.class).read(itemId).expired();
    }
}

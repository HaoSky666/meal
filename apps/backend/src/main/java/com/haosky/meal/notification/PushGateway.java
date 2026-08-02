package com.haosky.meal.notification;

import java.util.Map;

public interface PushGateway {
    boolean deliver(String channel, String token, Map<String, Object> event);
}

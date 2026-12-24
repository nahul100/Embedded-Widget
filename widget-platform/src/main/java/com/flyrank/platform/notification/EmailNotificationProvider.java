package com.flyrank.platform.notification;

import java.util.List;

public interface EmailNotificationProvider {

    void send(List<String> recipients, String subject, String body);
}

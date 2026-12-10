package com.bainamigo.perch;

import android.service.notification.NotificationListenerService;

/**
 * Empty on purpose. Having this service enabled under "Notification access"
 * is what lets Perch read the active media sessions (now playing + controls).
 */
public class PerchListener extends NotificationListenerService {
}

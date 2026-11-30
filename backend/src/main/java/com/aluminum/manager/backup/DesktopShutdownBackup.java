package com.aluminum.manager.backup;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
class DesktopShutdownBackup {
    private final BackupService backups;
    private final boolean enabled;

    DesktopShutdownBackup(BackupService backups,
            @Value("${aluminum.desktop-backup.stdin-shutdown-enabled:true}") boolean enabled) {
        this.backups = backups;
        this.enabled = enabled;
    }

    @EventListener(ApplicationReadyEvent.class)
    void listen() {
        if (!enabled) return;
        Thread reader = new Thread(() -> {
            try (var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                String command = input.readLine();
                if ("BACKUP_AND_EXIT".equals(command) || "BACKUP_LOCAL_AND_EXIT".equals(command)) {
                    try {
                        if ("BACKUP_LOCAL_AND_EXIT".equals(command)) backups.createDesktopBackup("handoff");
                        else backups.createShutdownBackup();
                    }
                    catch (Exception e) { System.err.println("Sao lưu khi đóng desktop thất bại: " + e.getMessage()); }
                    finally { System.exit(0); }
                }
            } catch (Exception e) {
                System.err.println("Không thực hiện được sao lưu khi đóng desktop: " + e.getMessage());
            }
        }, "desktop-shutdown-backup");
        reader.setDaemon(true);
        reader.start();
    }
}

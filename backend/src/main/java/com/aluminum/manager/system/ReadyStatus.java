package com.aluminum.manager.system;

public record ReadyStatus(String status, String database, String databaseName, String schemaVersion,
                          String application, String version, String revision, String databaseEngine) {}

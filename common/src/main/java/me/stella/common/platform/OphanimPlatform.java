package me.stella.common.platform;

import java.nio.file.Path;

// class for loading binding metadata only
public record OphanimPlatform(ServerPlatform platform, String version, Path dataDirectory) {}

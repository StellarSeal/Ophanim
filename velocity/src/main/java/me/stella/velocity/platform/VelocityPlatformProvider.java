package me.stella.velocity.platform;

import me.stella.common.platform.OphanimPlatform;
import me.stella.common.platform.PlatformProvider;
import me.stella.common.platform.ServerPlatform;
import me.stella.common.scheduler.TaskDispatcher;
import me.stella.velocity.OphanimVelocity;
import me.stella.velocity.dispatcher.VelocityTaskDispatcher;
import org.slf4j.Logger;

import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;

public class VelocityPlatformProvider implements PlatformProvider {

    @Override
    public OphanimPlatform create() {
        return new OphanimPlatform(ServerPlatform.VELOCITY,
                OphanimVelocity.server().getVersion().getVersion(),
                OphanimVelocity.dataDirectory());
    }

    @Override
    public TaskDispatcher dispatcher() {
        return new VelocityTaskDispatcher();
    }

    @Override
    public Handler logHandler() {
        Logger target = OphanimVelocity.get().logger();
        Formatter messages = new SimpleFormatter();
        return new Handler() {
            @Override
            public void publish(LogRecord record) {
                int level = record.getLevel().intValue();
                String message = messages.formatMessage(record);
                Throwable thrown = record.getThrown();
                if (level >= Level.SEVERE.intValue()) {
                    target.error(message, thrown);
                } else if (level >= Level.WARNING.intValue()) {
                    target.warn(message, thrown);
                } else if (level >= Level.INFO.intValue()) {
                    target.info(message, thrown);
                } else if (level >= Level.FINE.intValue()) {
                    target.debug(message, thrown);
                } else {
                    target.trace(message, thrown);
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
    }
}

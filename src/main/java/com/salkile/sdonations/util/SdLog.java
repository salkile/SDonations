package com.salkile.sdonations.util;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Thin logging facade.
 *
 * <p>Debug output is gated behind configuration; secrets must never be passed here — use
 * {@link Crypto#mask(String)} for anything credential-like.</p>
 */
public class SdLog {

    private final Logger logger;
    private volatile boolean debug;

    public SdLog(Logger logger) {
        this.logger = logger;
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    public boolean isDebug() {
        return debug;
    }

    public void info(String message) {
        logger.info(message);
    }

    public void info(String message, Object... args) {
        logger.info(format(message, args));
    }

    public void warn(String message) {
        logger.warning(message);
    }

    public void warn(String message, Object... args) {
        logger.warning(format(message, args));
    }

    public void error(String message) {
        logger.severe(message);
    }

    public void error(String message, Object... args) {
        logger.severe(format(message, args));
    }

    public void error(String message, Throwable throwable) {
        logger.log(Level.SEVERE, message, throwable);
    }

    public void debug(String message) {
        if (debug) {
            logger.info("[debug] " + message);
        }
    }

    public void debug(String message, Object... args) {
        if (debug) {
            logger.info("[debug] " + format(message, args));
        }
    }

    private static String format(String message, Object... args) {
        if (args == null || args.length == 0) {
            return message;
        }
        StringBuilder builder = new StringBuilder(message.length() + 32);
        int argIndex = 0;
        int cursor = 0;
        while (argIndex < args.length) {
            int marker = message.indexOf("{}", cursor);
            if (marker < 0) {
                break;
            }
            builder.append(message, cursor, marker).append(args[argIndex++]);
            cursor = marker + 2;
        }
        builder.append(message.substring(cursor));
        return builder.toString();
    }
}

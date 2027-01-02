package eu.chargetime.ocpp;

import org.eclipse.jdt.annotation.NonNullByDefault;

import eu.chargetime.ocpp.wss.WssFactoryBuilder;

/**
 * Same-package accessor for the library's package-private {@code enableWSS}.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
public final class WssListenerSupport {

    private WssListenerSupport() {
    }

    public static void enableWss(WebSocketListener listener, WssFactoryBuilder wssFactoryBuilder) {
        listener.enableWSS(wssFactoryBuilder);
    }
}

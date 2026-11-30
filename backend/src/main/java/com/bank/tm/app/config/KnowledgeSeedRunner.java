package com.bank.tm.app.config;

import com.bank.tm.core.service.TmCore;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Uygulama açılınca global açık kaynak dosyaları arka planda JSONL'e alır ve (LLM varsa) zenginleştirir; açılışı bloklamaz. */
@Component
public class KnowledgeSeedRunner {

    private final TmCore core;
    private final TmProperties props;

    public KnowledgeSeedRunner(TmCore core, TmProperties props) {
        this.core = core;
        this.props = props;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        TmProperties.Knowledge k = props.knowledge();
        boolean seed = k == null || k.seedOn();
        boolean enrich = k == null || k.enrichOn();
        if (core.globalSeed != null && seed) core.globalSeed.start(enrich);
    }
}

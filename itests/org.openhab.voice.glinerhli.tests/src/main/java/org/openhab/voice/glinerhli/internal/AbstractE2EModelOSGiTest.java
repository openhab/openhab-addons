/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.voice.glinerhli.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.voice.glinerhli.internal.GlinerHliConstants.SERVICE_PID;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.events.Event;
import org.openhab.core.events.EventSubscriber;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemBuilderFactory;
import org.openhab.core.items.ManagedMetadataProvider;
import org.openhab.core.items.Metadata;
import org.openhab.core.items.MetadataKey;
import org.openhab.core.items.events.ItemCommandEvent;
import org.openhab.core.types.Command;
import org.openhab.core.voice.text.HumanLanguageInterpreter;
import org.openhab.core.voice.text.InterpretationException;
import org.openhab.core.voice.text.InterpreterContext;
import org.openhab.core.voice.text.conversation.Conversation;
import org.openhab.core.voice.text.conversation.ConversationException;
import org.openhab.core.voice.text.conversation.ConversationRole;
import org.openhab.voice.glinerhli.internal.model.ModelManager;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base class for real-model end-to-end evaluations of the GLiNER HLI service registered in the OSGi runtime against
 * the {@code demo-items.json} item snapshot; subclasses provide the cases of one language. Requires the local models
 * configured by the {@code glinerhli.test.models}
 * system property (see {@code itest.bndrun}) and is skipped when they are absent.
 * <p>
 * Rejections are expected outcomes: chained interpreters (e.g. an LLM) handle what this interpreter cannot interpret
 * unambiguously, so a wrong interpretation is worse than a failed one.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public abstract class AbstractE2EModelOSGiTest extends AbstractGlinerHliOSGiTest {

    private static final long MODEL_LOAD_TIMEOUT_MS = 300_000;
    private static final long COMMAND_EVENT_TIMEOUT_MS = 10_000;

    /**
     * The location group the reject cases are evaluated in a second time. A speaker's location must not make an
     * unrelated utterance match.
     */
    private static final String REJECT_SPEAKER_LOCATION = "gLivingRoom";

    /**
     * @param speakerLocation name of the location group the utterance is spoken in, if any
     * @param expectedResponse the confirmation, if it is checked
     */
    protected record CommandCase(String utterance, @Nullable String speakerLocation, Set<String> expectedItems,
            Command expectedCommand, @Nullable String expectedResponse) {
    }

    /**
     * @param speakerLocation name of the location group the utterance is spoken in, if any
     */
    protected record QueryCase(String utterance, @Nullable String speakerLocation, String expectedSubstring) {
    }

    /**
     * @param inAnyLocation whether the utterance must also be rejected when spoken in a location
     */
    protected record RejectCase(String utterance, boolean inAnyLocation) {
    }

    protected static CommandCase command(String utterance, String expectedItem, Command expectedCommand) {
        return command(utterance, Set.of(expectedItem), expectedCommand);
    }

    protected static CommandCase command(String utterance, Set<String> expectedItems, Command expectedCommand) {
        return new CommandCase(utterance, null, expectedItems, expectedCommand, null);
    }

    protected static CommandCase command(String utterance, String expectedItem, Command expectedCommand,
            String expectedResponse) {
        return new CommandCase(utterance, null, Set.of(expectedItem), expectedCommand, expectedResponse);
    }

    protected static CommandCase commandIn(String speakerLocation, String utterance, String expectedItem,
            Command expectedCommand) {
        return new CommandCase(utterance, speakerLocation, Set.of(expectedItem), expectedCommand, null);
    }

    protected static QueryCase query(String utterance, String expectedSubstring) {
        return new QueryCase(utterance, null, expectedSubstring);
    }

    protected static QueryCase queryIn(String speakerLocation, String utterance, String expectedSubstring) {
        return new QueryCase(utterance, speakerLocation, expectedSubstring);
    }

    protected static RejectCase reject(String utterance) {
        return new RejectCase(utterance, true);
    }

    /**
     * Creates a case for an utterance that matches items in several locations. It is only rejected when spoken without
     * a location.
     */
    protected static RejectCase rejectWithoutLocation(String utterance) {
        return new RejectCase(utterance, false);
    }

    /**
     * @return the locale of all utterances of this test
     */
    protected abstract Locale locale();

    /**
     * @return utterances that must post exactly the expected command
     */
    protected abstract List<CommandCase> commandCases();

    /**
     * @return state queries whose response must contain the expected text
     */
    protected abstract List<QueryCase> queryCases();

    /**
     * @return utterances that must fail interpretation, so that a chained interpreter can handle them
     */
    protected abstract List<RejectCase> rejectCases();

    /**
     * @return a state query in {@link #locale()} that succeeds once the models are loaded
     */
    protected abstract String readinessQuery();

    /**
     * The demo snapshot has no metadata. Users add synonyms in their own language, so each language provides its own.
     *
     * @return the synonyms metadata values to add, by item name
     */
    protected Map<String, String> itemSynonyms() {
        return Map.of();
    }

    private static final String I18N_PID = "org.openhab.i18n";
    private static final String SYNONYMS_NAMESPACE = "synonyms";

    private final Logger logger = LoggerFactory.getLogger(getClass());
    private final List<ItemCommandEvent> commandEvents = new CopyOnWriteArrayList<>();
    private final List<MetadataKey> addedSynonyms = new ArrayList<>();
    private @Nullable Configuration configuration;
    private @Nullable Configuration i18nConfiguration;

    @BeforeEach
    public void setUp() throws IOException {
        Path modelsDir = Path.of(System.getProperty("glinerhli.test.models",
                Path.of(System.getProperty("user.home"), ".cache", "openhab-voice-glinerhli-test-models").toString()));
        GlinerHliConfiguration defaults = new GlinerHliConfiguration();
        String glinerRepoId = System.getProperty("glinerhli.test.repo", "");
        if (glinerRepoId.isBlank()) {
            glinerRepoId = defaults.glinerRepoId;
        }
        Path glinerDir = ModelManager.resolveRepositoryDir(modelsDir, GlinerHliConstants.GLINER_SUBDIR, glinerRepoId);
        Path embeddingDir = ModelManager.resolveRepositoryDir(modelsDir, GlinerHliConstants.EMBEDDING_SUBDIR,
                defaults.embeddingRepoId);
        Assumptions.assumeTrue(
                Files.isRegularFile(glinerDir.resolve("gliner2_config.json"))
                        && Files.isRegularFile(embeddingDir.resolve(defaults.embeddingModelRelPath)),
                "Skipping real-model evaluation because models are absent in " + modelsDir.toAbsolutePath());

        registerItems(DemoItems.load(Objects.requireNonNull(getService(ItemBuilderFactory.class))));
        ManagedMetadataProvider metadataProvider = Objects.requireNonNull(getService(ManagedMetadataProvider.class));
        itemSynonyms().forEach((itemName, synonyms) -> {
            MetadataKey key = new MetadataKey(SYNONYMS_NAMESPACE, itemName);
            metadataProvider.add(new Metadata(key, synonyms, Map.of()));
            addedSynonyms.add(key);
        });
        registerService(new EventSubscriber() {
            @Override
            public Set<String> getSubscribedEventTypes() {
                return Set.of(ItemCommandEvent.TYPE);
            }

            @Override
            public void receive(Event event) {
                if (event instanceof ItemCommandEvent commandEvent) {
                    commandEvents.add(commandEvent);
                }
            }
        }, EventSubscriber.class.getName());

        ConfigurationAdmin configurationAdmin = getService(ConfigurationAdmin.class);
        assertNotNull(configurationAdmin);
        // The interpreter only supports the language of the system locale, in which it indexes the items
        Configuration i18nConfig = configurationAdmin.getConfiguration(I18N_PID, null);
        Hashtable<String, Object> i18nProperties = new Hashtable<>();
        i18nProperties.put("language", locale().getLanguage());
        i18nConfig.update(i18nProperties);
        i18nConfiguration = i18nConfig;
        LocaleProvider localeProvider = Objects.requireNonNull(getService(LocaleProvider.class));
        waitForAssert(() -> assertEquals(locale().getLanguage(), localeProvider.getLocale().getLanguage()));
        Configuration config = configurationAdmin.getConfiguration(SERVICE_PID, null);
        Hashtable<String, Object> properties = new Hashtable<>();
        properties.put("modelBasePath", modelsDir.toAbsolutePath().toString());
        properties.put("autoDownloadModels", false);
        properties.put("enableLockCommands", true);
        properties.put("glinerRepoId", glinerRepoId);
        String variant = System.getProperty("glinerhli.test.variant", "");
        if (!variant.isBlank()) {
            properties.put("glinerVariant", variant);
        }
        config.update(properties);
        configuration = config;
    }

    @AfterEach
    public void tearDown() throws IOException {
        Configuration config = configuration;
        if (config != null) {
            config.delete();
        }
        Configuration i18nConfig = i18nConfiguration;
        if (i18nConfig != null) {
            i18nConfig.delete();
        }
        if (!addedSynonyms.isEmpty()) {
            ManagedMetadataProvider metadataProvider = Objects
                    .requireNonNull(getService(ManagedMetadataProvider.class));
            addedSynonyms.forEach(metadataProvider::remove);
            addedSynonyms.clear();
        }
    }

    @Test
    public void evaluatesRealModelsAgainstDemoServerItems() throws IOException {
        HumanLanguageInterpreter interpreter = getService(HumanLanguageInterpreter.class,
                GlinerHumanLanguageInterpreter.class);
        assertNotNull(interpreter);
        // The component reloads its models asynchronously after the configuration update
        waitForAssert(() -> assertDoesNotThrow(() -> interpreter.interpret(locale(), readinessQuery())),
                MODEL_LOAD_TIMEOUT_MS, 1000);

        StringBuilder report = new StringBuilder();
        int failures = 0;
        for (CommandCase tc : commandCases()) {
            failures += evaluateCommand(interpreter, tc, report) ? 0 : 1;
        }
        for (QueryCase qc : queryCases()) {
            failures += evaluateQuery(interpreter, qc, report) ? 0 : 1;
        }
        for (RejectCase rc : rejectCases()) {
            failures += evaluateReject(interpreter, rc.utterance(), null, report) ? 0 : 1;
            if (rc.inAnyLocation()) {
                failures += evaluateReject(interpreter, rc.utterance(), REJECT_SPEAKER_LOCATION, report) ? 0 : 1;
            }
        }
        logger.info("Demo server E2E evaluation:\n{}", report);
        writeReport(report, failures);
        assertEquals(0, failures, "Some demo E2E cases failed:\n" + report);
    }

    /**
     * Writes the report to the directory of the {@code glinerhli.test.reports} system property (see
     * {@code itest.bndrun}), as the runtime only logs warnings, so that the results are visible for passing runs too.
     */
    private void writeReport(StringBuilder report, int failures) throws IOException {
        String reportsDir = System.getProperty("glinerhli.test.reports", "");
        if (reportsDir.isBlank()) {
            return;
        }
        Path reportFile = Files.createDirectories(Path.of(reportsDir)).resolve(getClass().getSimpleName() + ".txt");
        Files.writeString(reportFile, String.format("Demo server E2E evaluation (%s): %d failures%n%n%s",
                locale().getLanguage(), failures, report));
    }

    private String interpret(HumanLanguageInterpreter interpreter, String utterance, @Nullable String speakerLocation)
            throws InterpretationException {
        if (speakerLocation == null) {
            return interpreter.interpret(locale(), utterance);
        }
        Conversation conversation = new Conversation("e2e");
        try {
            conversation.addMessage(ConversationRole.USER, utterance);
        } catch (ConversationException e) {
            throw new IllegalStateException(e);
        }
        return interpreter.interpret(locale(),
                new InterpreterContext(conversation, itemTools(), speakerLocation, null));
    }

    private static String describe(String utterance, @Nullable String speakerLocation) {
        return speakerLocation == null ? utterance : utterance + " @ " + speakerLocation;
    }

    private boolean evaluateCommand(HumanLanguageInterpreter interpreter, CommandCase tc, StringBuilder report) {
        commandEvents.clear();
        String utterance = describe(tc.utterance(), tc.speakerLocation());
        String response;
        try {
            response = interpret(interpreter, tc.utterance(), tc.speakerLocation());
        } catch (InterpretationException e) {
            report.append(String.format("FAIL [%s] rejected: %s%n", utterance, e.getMessage()));
            return false;
        }
        boolean received = waitFor(() -> receivedExpectedCommands(tc), COMMAND_EVENT_TIMEOUT_MS, 50);
        Set<String> allowedItems = tc.expectedItems().stream().flatMap(item -> allowedTargets(item).stream())
                .collect(Collectors.toSet());
        // The runtime forwards a group command to the members asynchronously; wait for all of them, otherwise they
        // arrive during the next case and are counted as its unexpected commands
        received = received && waitFor(() -> commandEvents.stream().map(ItemCommandEvent::getItemName)
                .collect(Collectors.toSet()).containsAll(allowedItems), COMMAND_EVENT_TIMEOUT_MS, 50);
        List<String> unexpected = commandEvents.stream().filter(e -> !allowedItems.contains(e.getItemName()))
                .map(e -> e.getItemName() + "=" + e.getItemCommand()).toList();
        if (!received || !unexpected.isEmpty()) {
            report.append(String.format("FAIL [%s] expected (%s, %s), got %s%n", utterance, tc.expectedItems(),
                    tc.expectedCommand(), commandEvents.stream().map(e -> e.getItemName() + "=" + e.getItemCommand())
                            .collect(Collectors.joining(", "))));
            return false;
        }
        String expectedResponse = tc.expectedResponse();
        boolean confirmed = expectedResponse == null || expectedResponse.equals(response);
        report.append(String.format("%s [%s] -> (%s, %s) '%s'%n", confirmed ? "PASS" : "FAIL", utterance,
                tc.expectedItems(), tc.expectedCommand(), response));
        return confirmed;
    }

    private boolean evaluateQuery(HumanLanguageInterpreter interpreter, QueryCase qc, StringBuilder report) {
        String utterance = describe(qc.utterance(), qc.speakerLocation());
        try {
            String response = interpret(interpreter, qc.utterance(), qc.speakerLocation());
            boolean pass = response.contains(qc.expectedSubstring());
            report.append(String.format("%s [%s] -> '%s'%n", pass ? "PASS" : "FAIL", utterance, response));
            return pass;
        } catch (InterpretationException e) {
            report.append(String.format("FAIL [%s] rejected: %s%n", utterance, e.getMessage()));
            return false;
        }
    }

    private boolean evaluateReject(HumanLanguageInterpreter interpreter, String utterance,
            @Nullable String speakerLocation, StringBuilder report) {
        try {
            String response = interpret(interpreter, utterance, speakerLocation);
            report.append(String.format("FAIL [%s] expected rejection, got '%s'%n",
                    describe(utterance, speakerLocation), response));
            return false;
        } catch (InterpretationException e) {
            report.append(
                    String.format("PASS [%s] rejected: %s%n", describe(utterance, speakerLocation), e.getMessage()));
            return true;
        }
    }

    private boolean receivedExpectedCommands(CommandCase tc) {
        return commandEvents.stream().filter(e -> tc.expectedCommand().equals(e.getItemCommand()))
                .map(ItemCommandEvent::getItemName).collect(Collectors.toSet()).containsAll(tc.expectedItems());
    }

    /**
     * Returns the item and, for a group, all items the runtime forwards its command to: its members and, recursively,
     * the members of member groups.
     */
    private Set<String> allowedTargets(String itemName) {
        Set<String> names = new HashSet<>();
        collectTargets(itemRegistry.get(itemName), names);
        names.add(itemName);
        return names;
    }

    private static void collectTargets(@Nullable Item item, Set<String> names) {
        if (item instanceof GroupItem group) {
            for (Item member : group.getMembers()) {
                if (names.add(member.getName())) {
                    collectTargets(member, names);
                }
            }
        }
    }
}

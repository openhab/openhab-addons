/**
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

package helper.rules;

import static org.openhab.automation.java223.common.Java223Constants.ANNOTATION_DEFAULT;

import java.lang.annotation.Annotation;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.automation.Condition;
import org.openhab.core.automation.Module;
import org.openhab.core.automation.Trigger;
import org.openhab.core.automation.module.script.rulesupport.shared.ScriptedAutomationManager;
import org.openhab.core.automation.util.ConditionBuilder;
import org.openhab.core.automation.util.ModuleBuilder;
import org.openhab.core.automation.util.TriggerBuilder;
import org.openhab.core.config.core.Configuration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import helper.rules.annotations.ChannelEventTrigger;
import helper.rules.annotations.CronTrigger;
import helper.rules.annotations.DateTimeTrigger;
import helper.rules.annotations.DayOfWeekCondition;
import helper.rules.annotations.EphemerisDaysetCondition;
import helper.rules.annotations.EphemerisHolidayCondition;
import helper.rules.annotations.EphemerisNotHolidayCondition;
import helper.rules.annotations.EphemerisWeekdayCondition;
import helper.rules.annotations.EphemerisWeekendCondition;
import helper.rules.annotations.GenericAutomationTrigger;
import helper.rules.annotations.GenericCompareCondition;
import helper.rules.annotations.GenericEventCondition;
import helper.rules.annotations.GenericEventTrigger;
import helper.rules.annotations.GroupCommandTrigger;
import helper.rules.annotations.GroupStateChangeTrigger;
import helper.rules.annotations.GroupStateUpdateTrigger;
import helper.rules.annotations.ItemCommandTrigger;
import helper.rules.annotations.ItemStateChangeTrigger;
import helper.rules.annotations.ItemStateCondition;
import helper.rules.annotations.ItemStateUpdateTrigger;
import helper.rules.annotations.Rule;
import helper.rules.annotations.SystemStartlevelTrigger;
import helper.rules.annotations.ThingStatusChangeTrigger;
import helper.rules.annotations.ThingStatusUpdateTrigger;
import helper.rules.annotations.TimeOfDayCondition;
import helper.rules.annotations.TimeOfDayTrigger;

/**
 * Parse annotated method in a script and create rule accordingly
 *
 * @author Gwendal Roulleau - Initial contribution, based on work from Jürgen Weber and Jan N. Klug
 */
@NonNullByDefault
public class RuleAnnotationParser {

    private static final Logger logger = LoggerFactory.getLogger(RuleAnnotationParser.class);

    public static final Map<Class<? extends Annotation>, String> TRIGGER_FROM_ANNOTATION = Map.ofEntries(
            Map.entry(ItemCommandTrigger.class, "core.ItemCommandTrigger"),
            Map.entry(ItemStateChangeTrigger.class, "core.ItemStateChangeTrigger"),
            Map.entry(ItemStateUpdateTrigger.class, "core.ItemStateUpdateTrigger"),
            Map.entry(GroupCommandTrigger.class, "core.GroupCommandTrigger"),
            Map.entry(GroupStateChangeTrigger.class, "core.GroupStateChangeTrigger"),
            Map.entry(GroupStateUpdateTrigger.class, "core.GroupStateUpdateTrigger"),
            Map.entry(ChannelEventTrigger.class, "core.ChannelEventTrigger"),
            Map.entry(CronTrigger.class, "timer.GenericCronTrigger"),
            Map.entry(DateTimeTrigger.class, "timer.DateTimeTrigger"),
            Map.entry(TimeOfDayTrigger.class, "timer.TimeOfDayTrigger"),
            Map.entry(GenericEventTrigger.class, "core.GenericEventTrigger"),
            Map.entry(ThingStatusUpdateTrigger.class, "core.ThingStatusUpdateTrigger"),
            Map.entry(ThingStatusChangeTrigger.class, "core.ThingStatusChangeTrigger"),
            Map.entry(SystemStartlevelTrigger.class, "core.SystemStartlevelTrigger"));

    public static final Map<Class<? extends Annotation>, String> CONDITION_FROM_ANNOTATION = Map.ofEntries(
            Map.entry(ItemStateCondition.class, "core.ItemStateCondition"),
            Map.entry(GenericCompareCondition.class, "core.GenericCompareCondition"),
            Map.entry(DayOfWeekCondition.class, "timer.DayOfWeekCondition"),
            Map.entry(EphemerisWeekdayCondition.class, "ephemeris.WeekdayCondition"),
            Map.entry(EphemerisWeekendCondition.class, "ephemeris.WeekendCondition"),
            Map.entry(EphemerisHolidayCondition.class, "ephemeris.HolidayCondition"),
            Map.entry(EphemerisNotHolidayCondition.class, "ephemeris.NotHolidayCondition"),
            Map.entry(EphemerisDaysetCondition.class, "ephemeris.DaysetCondition"),
            Map.entry(GenericEventCondition.class, "core.GenericEventCondition"),
            Map.entry(TimeOfDayCondition.class, "core.TimeOfDayCondition"));

    /**
     * The conditions that need their input to be connected to an output of one of the triggers of the rule.
     *
     * <p>
     * Most of the conditions of openHAB (e.g. {@code core.ItemStateCondition}) are self-contained: they get the data
     * they need from the registries and do not declare any input. The generic conditions on the contrary are pure: they
     * only get their data from the output of a trigger, through an input connection. Without such a connection, the
     * condition is never satisfied and the rule never executes its code.
     *
     * <p>
     * The key of the map is the annotation, the value describes the input to connect and the output of the trigger to
     * connect it to.
     */
    public static final Map<Class<? extends Annotation>, InputConnection> CONDITION_INPUT_FROM_ANNOTATION = Map
            .ofEntries(
                    Map.entry(GenericCompareCondition.class, new InputConnection("input", "event")),
                    Map.entry(GenericEventCondition.class, new InputConnection("event", "event")));

    /**
     * The type UIDs of the triggers that provide an output usable by the generic conditions.
     */
    public static final Set<String> TRIGGER_WITH_EVENT_OUTPUT = Set.of("core.ChannelEventTrigger",
            "core.GenericEventTrigger", "core.GroupCommandTrigger", "core.GroupStateChangeTrigger",
            "core.GroupStateUpdateTrigger", "core.ItemCommandTrigger", "core.ItemStateChangeTrigger",
            "core.ItemStateUpdateTrigger", "core.ThingStatusChangeTrigger", "core.ThingStatusUpdateTrigger");

    /**
     * Describes the connection of the input of a condition to an output of a trigger.
     *
     * @param inputName the name of the input of the condition, as declared by the module type
     * @param outputName the name of the output of the trigger the input has to be connected to
     */
    public record InputConnection(String inputName, String outputName) {
    }

    /**
     * Parse annotated method in a script and create rule accordingly
     * @param script the script to parse
     * @param name the name of the caller. Used for rule id unique name generation, so should also be unique.
     * @param automationManager the automation manager to add the rule to
     */
    @SuppressWarnings({ "unused", "null" })
    public static void parse(Object script, String name, ScriptedAutomationManager automationManager)
            throws IllegalArgumentException, RuleParserException {
        Class<?> c = script.getClass();

        logger.debug("Parsing: {}", c.getName());

        List<AccessibleObject> members = new ArrayList<>();
        Collections.addAll(members, c.getDeclaredFields());
        Collections.addAll(members, c.getDeclaredMethods());

        for (AccessibleObject member : members) {

            Rule ra = member.getAnnotation(Rule.class);
            if (ra == null) {
                continue;
            }
            if (ra.disabled()) {
                logger.debug("Ignoring disabled rule");
                continue;
            }

            // extract an action from the annotated member
            Java223Rule simpleRule;
            String memberName;
            if (member instanceof Field fieldMember) {
                simpleRule = new Java223Rule(script, fieldMember);
                memberName = fieldMember.getName();
            } else if (member instanceof Method methodMember) {
                simpleRule = new Java223Rule(script, methodMember);
                memberName = methodMember.getName();
            } else {
                continue;
            }

            // name and description
            String ruleName = chooseFirstOk(ra.name(), memberName);
            String ruleDescription = chooseFirstOk(ra.description(),
                    script.getClass().getSimpleName() + "/" + ruleName);
            simpleRule.setName(ruleName);
            simpleRule.setDescription(ruleDescription);

            // uid
            String defaultUid = sanitizeId(ruleName + "_" + md5Hex(name));
            simpleRule.setUid(chooseFirstOk(ra.uid(), defaultUid));

            // tags
            simpleRule.setTags(Set.of(ra.tags()));

            // triggers
            List<Trigger> triggers = new ArrayList<>();
            TRIGGER_FROM_ANNOTATION
                    .entrySet().stream().map(annotation -> getModuleForAnnotation(member, annotation.getKey(),
                            annotation.getValue(), ModuleBuilder::createTrigger, ruleName))
                    .flatMap(Collection::stream).forEach(triggers::add);
            Arrays.stream(member.getDeclaredAnnotationsByType(GenericAutomationTrigger.class))
                    .map(annotation -> getGenericAutomationTrigger(annotation, ruleName)).forEach(triggers::add);
            simpleRule.setTriggers(triggers);

            // condition
            List<Condition> conditions = CONDITION_FROM_ANNOTATION.entrySet().stream()
                    .map(annotationClazz -> getConditionsForAnnotation(member, annotationClazz.getKey(), annotationClazz.getValue(), ruleName, triggers))
                    .flatMap(Collection::stream).toList();
            simpleRule.setConditions(conditions);

            // log everything
            if (logger.isDebugEnabled()) {
                logger.debug("Parsing result field {}", memberName);
                logger.debug("Parsing result @Rule(name = {})", ruleName);
                for (Trigger trigger : simpleRule.getTriggers()) {
                    logger.debug("Parsing result Trigger(id = {}, uid = {})", trigger.getId(), trigger.getTypeUID());
                    logger.debug("Parsing result Configuration: {}", trigger.getConfiguration());
                }
            }

            // create rule
            automationManager.addRule(simpleRule);
        }
    }

    private static String chooseFirstOk(String... choices) {
        for (String choice : choices) {
            if (choice != null && !choice.isBlank() && !choice.equals(ANNOTATION_DEFAULT)) {
                return choice;
            }
        }
        return "";
    }

    private static Trigger getGenericAutomationTrigger(GenericAutomationTrigger annotation, String ruleName) {
        String typeUid = annotation.typeUid();
        Configuration configuration = new Configuration();
        for (String param : annotation.params()) {
            String[] parts = param.split("=");
            if (parts.length != 2) {
                logger.warn("Ignoring '{}' in trigger for '{}', can not determine key and value", param, ruleName);
                continue;
            }
            configuration.put(parts[0], parts[1]);
        }
        return TriggerBuilder.create().withTypeUID(typeUid).withId(sanitizeTriggerId(ruleName, annotation.hashCode()))
                .withConfiguration(configuration).build();
    }

    /**
     * Creates the conditions of a rule from the annotations of the given type found on the given member.
     *
     * @param member the annotated member holding the conditions
     * @param clazz the type of the condition annotation
     * @param typeUid the type UID of the condition to create
     * @param ruleName the name of the rule, used to build the identifier of the module
     * @param triggers the triggers of the rule
     * @param <T> the type of the condition annotation
     * @return the conditions created from the annotations
     */
    private static <T extends Annotation> List<Condition> getConditionsForAnnotation(AccessibleObject member,
            Class<T> clazz, String typeUid, String ruleName, List<Trigger> triggers) {
        T[] annotations = member.getDeclaredAnnotationsByType(clazz);
        InputConnection inputConnection = CONDITION_INPUT_FROM_ANNOTATION.get(clazz);
        return Arrays.stream(annotations).map(annotation -> {
            Configuration configuration = getAnnotationConfiguration(annotation);
            if (inputConnection != null) {
                // the input of a generic condition is not a configuration parameter of the module type, it is an input
                // connection to the output of a trigger. Keeping it in the configuration would be ignored by the
                // condition handler, which reads the input from the connection.
                configuration.remove(inputConnection.inputName());
            }
            ConditionBuilder conditionBuilder = ConditionBuilder.create()
                    .withId(sanitizeTriggerId(ruleName, annotation.hashCode())).withTypeUID(typeUid)
                    .withConfiguration(configuration);
            if (inputConnection != null) {
                Map<String, String> inputs = getConditionInputs(inputConnection, triggers);
                if (inputs != null) {
                    conditionBuilder.withInputs(inputs);
                }
            }
            return conditionBuilder.build();
        }).toList();
    }

    /**
     * Builds the input connections of a condition, connecting its input to the output of the first trigger of the rule
     * providing that output.
     *
     * @param inputConnection the description of the connection to establish
     * @param triggers the triggers of the rule
     * @return the connections of the condition, or {@code null} when no trigger provides the expected output
     */
    private static @Nullable Map<String, String> getConditionInputs(InputConnection inputConnection,
            List<Trigger> triggers) {
        for (Trigger trigger : triggers) {
            if (TRIGGER_WITH_EVENT_OUTPUT.contains(trigger.getTypeUID())) {
                return Map.of(inputConnection.inputName(), trigger.getId() + "." + inputConnection.outputName());
            }
        }
        logger.warn("No trigger of the rule provides the output '{}', the input '{}' of the condition cannot be "
                + "connected and the condition will never be satisfied", inputConnection.outputName(),
                inputConnection.inputName());
        return null;
    }

    private static <T extends Annotation, R extends Module> List<R> getModuleForAnnotation(
            AccessibleObject accessibleObject, Class<T> clazz, String typeUid, Supplier<ModuleBuilder<?, R>> builder,
            String ruleName) {
        T[] annotations = accessibleObject.getDeclaredAnnotationsByType(clazz);
        return Arrays.stream(annotations)
                .map(annotation -> builder.get().withId(sanitizeTriggerId(ruleName, annotation.hashCode()))
                        .withTypeUID(typeUid).withConfiguration(getAnnotationConfiguration(annotation)).build())
                .toList();
    }

    private static Configuration getAnnotationConfiguration(Annotation annotation) {
        Map<String, Object> configuration = new HashMap<>();
        for (Method method : annotation.annotationType().getDeclaredMethods()) {
            try {
                if (method.getParameterCount() == 0) {
                    Object parameterValue = method.invoke(annotation);
                    if (parameterValue == null || ANNOTATION_DEFAULT.equals(parameterValue)) {
                        continue;
                    }
                    if (parameterValue instanceof String[]) {
                        configuration.put(method.getName(), Arrays.asList((String[]) parameterValue));
                    } else if (parameterValue instanceof Integer) {
                        configuration.put(method.getName(), BigDecimal.valueOf((Integer) parameterValue));
                    } else {
                        configuration.put(method.getName(), parameterValue);
                    }
                }
            } catch (IllegalAccessException | InvocationTargetException e) {
                // ignore private fields
            }
        }
        return new Configuration(configuration);
    }

    private static String sanitizeTriggerId(String ruleName, int index) {
        return sanitizeId(ruleName + "_" + index);
    }

    private static String sanitizeId(String id) {
        return id.replaceAll("[^a-zA-Z0-9_]", "_");
    }

    /**
     * Encodes a string with MD5 and returns the hexadecimal result.
     *
     * @param input The string to encode.
     * @return The MD5 hash of the input string as a hexadecimal string.
     */
    private static String md5Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] messageDigest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : messageDigest) {
                hexString.append(String.format("%02x", b));
            }
            return hexString.toString();
        } catch (NoSuchAlgorithmException e) {
            // This should ideally not happen as MD5 is a standard algorithm
           return ("MD5 algorithm not found. Should not happen");
        }
    }
}

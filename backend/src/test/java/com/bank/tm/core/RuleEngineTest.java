package com.bank.tm.core;

import com.bank.tm.core.domain.Review;
import com.bank.tm.core.model.AuthMethod;
import com.bank.tm.core.model.Component;
import com.bank.tm.core.model.ComponentType;
import com.bank.tm.core.model.Confidence;
import com.bank.tm.core.model.DataClass;
import com.bank.tm.core.model.DataFlow;
import com.bank.tm.core.model.Evidence;
import com.bank.tm.core.model.SystemInfo;
import com.bank.tm.core.model.SystemModel;
import com.bank.tm.core.model.ThreatCandidate;
import com.bank.tm.core.model.Zone;
import com.bank.tm.core.rules.Condition;
import com.bank.tm.core.rules.ConditionEvaluator;
import com.bank.tm.core.rules.ConditionParser;
import com.bank.tm.core.rules.Facts;
import com.bank.tm.core.rules.Operator;
import com.bank.tm.core.rules.OperatorRegistry;
import com.bank.tm.core.rules.RuleRepository;
import com.bank.tm.core.rules.ThreatCandidateEngine;
import com.bank.tm.core.util.Json;
import com.bank.tm.core.validation.ModelValidator;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuleEngineTest {

    static SystemModel bankingModel() {
        Evidence ev = new Evidence("D1", "2", "örnek");
        List<Component> comps = List.of(
                new Component("C1", "Web Application", ComponentType.WEB_APP, null, Zone.INTERNET, true, AuthMethod.JWT,
                        List.of(), "", ev, Confidence.HIGH, null),
                new Component("C2", "Customer API", ComponentType.API, null, Zone.DMZ, true, AuthMethod.JWT,
                        List.of(DataClass.CUSTOMER), "", ev, Confidence.HIGH, null),
                new Component("C3", "Customer Database", ComponentType.DATABASE, "PostgreSQL", Zone.INTERNAL, false,
                        AuthMethod.SERVICE_ACCOUNT, List.of(DataClass.PII, DataClass.FINANCIAL), "", ev, Confidence.HIGH, null));
        List<DataFlow> flows = List.of(
                new DataFlow("F1", "C1", "C2", "", "HTTPS", AuthMethod.JWT, true, List.of(), ev, Confidence.HIGH, null),
                new DataFlow("F2", "C2", "C3", "", "SQL", AuthMethod.UNKNOWN, null, List.of(DataClass.PII), ev, Confidence.HIGH, null));
        SystemModel raw = new SystemModel("1.0", new SystemInfo("Banking Application", ""), comps, flows, List.of(), List.of(), List.of());
        return new ModelValidator().validate(raw, List.of(), true).model();
    }

    @Test
    void operatorsAndConditions() {
        OperatorRegistry ops = new OperatorRegistry();
        ConditionParser parser = new ConditionParser(ops);
        ConditionEvaluator eval = new ConditionEvaluator(ops);
        Condition c = parser.parse(Json.tree("""
                {"all":[{"fact":"a","op":"eq","value":"X"},
                        {"any":[{"fact":"b","op":"containsAny","value":["P","Q"]},{"fact":"c","op":"isTrue"}]},
                        {"not":{"fact":"d","op":"in","value":[1,2]}}]}"""), "test");
        assertTrue(eval.evaluate(c, Map.of("a", "X", "b", List.of("Q"), "d", 3)));
        assertFalse(eval.evaluate(c, Map.of("a", "X", "b", List.of("Z"), "d", 3)));
        assertFalse(eval.evaluate(c, Map.of("a", "X", "b", List.of("P"), "d", 2)));
        // ne: null != true
        Condition ne = parser.parse(Json.tree("{\"fact\":\"enc\",\"op\":\"ne\",\"value\":true}"), "t");
        assertTrue(eval.evaluate(ne, Map.of()));
    }

    @Test
    void unknownOperatorIsRejectedAtLoad() {
        ConditionParser parser = new ConditionParser(new OperatorRegistry());
        assertThrows(IllegalArgumentException.class,
                () -> parser.parse(Json.tree("{\"fact\":\"a\",\"op\":\"between\",\"value\":1}"), "kural"));
    }

    @Test
    void customOperatorCanBeRegistered() {
        OperatorRegistry ops = new OperatorRegistry();
        ops.register(new Operator() {
            public String name() { return "startsWith"; }
            public boolean test(Object a, Object e) { return a != null && a.toString().startsWith(e.toString()); }
        });
        Condition c = new ConditionParser(ops).parse(Json.tree("{\"fact\":\"n\",\"op\":\"startsWith\",\"value\":\"Cus\"}"), "t");
        assertTrue(new ConditionEvaluator(ops).evaluate(c, Map.of("n", "Customer API")));
    }

    @Test
    void candidatesFromDatasetRules() {
        OperatorRegistry ops = new OperatorRegistry();
        RuleRepository rules = new RuleRepository(Fixtures.datasets().resolve("rules"), ops);
        SystemModel model = bankingModel();
        assertEquals(Boolean.TRUE, model.flow("F2").orElseThrow().crossesTrustBoundary());
        List<ThreatCandidate> list = new ThreatCandidateEngine(rules, new ConditionEvaluator(ops)).generate(model, null);
        List<String> ids = list.stream().map(ThreatCandidate::id).toList();
        assertTrue(ids.contains("TR-F-T-02:F2"), "SQL enjeksiyonu adayı beklenir: " + ids);
        assertTrue(ids.contains("TR-C-I-01:C3"), "Veritabanı ifşa adayı beklenir");
        assertTrue(ids.contains("TR-F-S-01:F2"), "Kimlik doğrulaması bilinmeyen sınır geçen akış");
        assertTrue(ids.contains("TR-C-I-03:C2"), "BOLA adayı");
        assertFalse(ids.contains("TR-F-S-01:F1"), "JWT ile doğrulanan akış için kimlik adayı beklenmez");
        ThreatCandidate sql = list.stream().filter(c -> c.id().equals("TR-F-T-02:F2")).findFirst().orElseThrow();
        assertEquals("Customer API üzerinden Customer Database veritabanına SQL enjeksiyonu", sql.title());
    }

    private static Component comp(String id, String name, ComponentType type, Zone zone, AuthMethod auth, DataClass... data) {
        return new Component(id, name, type, null, zone, zone == Zone.INTERNET, auth, List.of(data), "",
                new Evidence("D1", "1", "örnek"), Confidence.HIGH, null);
    }

    private static List<String> candidateIds(List<Component> comps, List<DataFlow> flows, Map<String, Object> answers) {
        OperatorRegistry ops = new OperatorRegistry();
        RuleRepository rules = new RuleRepository(Fixtures.datasets().resolve("rules"), ops);
        SystemModel model = new ModelValidator().validate(new SystemModel("1.0", new SystemInfo("t", ""), comps, flows,
                List.of(), List.of(), List.of()), List.of(), true).model();
        Review review = answers == null ? null : new Review("r", "R-1", "t", null, null, null, null, null, null,
                null, null, null, answers, false, "u", null, null);
        return new ThreatCandidateEngine(rules, new ConditionEvaluator(ops)).generate(model, review).stream()
                .map(ThreatCandidate::id).filter(i -> i.matches("TR-(AI|PAY|AUTH)-.*")).toList();
    }

    @Test
    void domainRulesFireOnMatchingComponents() {
        Evidence ev = new Evidence("D1", "1", "örnek");
        List<String> ids = candidateIds(List.of(
                comp("C1", "Mobil Uygulama", ComponentType.MOBILE_APP, Zone.INTERNET, AuthMethod.UNKNOWN),
                comp("C2", "Giriş ve OTP Servisi", ComponentType.API, Zone.INTERNET, AuthMethod.JWT),
                comp("C3", "LLM Asistan Servisi", ComponentType.API, Zone.INTERNET, AuthMethod.JWT),
                comp("C4", "Dış LLM Sağlayıcı", ComponentType.THIRD_PARTY_SYSTEM, Zone.THIRD_PARTY, AuthMethod.API_KEY),
                comp("C5", "Para Transferi Servisi", ComponentType.SERVICE, Zone.INTERNAL, AuthMethod.UNKNOWN),
                comp("C6", "Limit Kontrol Servisi", ComponentType.SERVICE, Zone.INTERNAL, AuthMethod.UNKNOWN),
                comp("C7", "Kart Veritabanı", ComponentType.DATABASE, Zone.INTERNAL, AuthMethod.UNKNOWN, DataClass.CARD),
                comp("C8", "Yönetim Paneli", ComponentType.WEB_APP, Zone.INTERNAL, AuthMethod.SSO)),
                List.of(new DataFlow("F1", "C3", "C4", "", "HTTPS", AuthMethod.API_KEY, true, List.of(DataClass.CUSTOMER),
                                ev, Confidence.HIGH, null),
                        new DataFlow("F2", "C1", "C5", "", "HTTPS", AuthMethod.JWT, true, List.of(), ev, Confidence.HIGH, null)),
                null);
        for (String expected : List.of("TR-AI-01:C3", "TR-AI-01:C4", "TR-AI-02:F1", "TR-AI-03:C3", "TR-AI-04:C3",
                "TR-AI-05:C3", "TR-PAY-01:C5", "TR-PAY-02:C5", "TR-PAY-03:F2", "TR-PAY-04:C6", "TR-PAY-05:C7",
                "TR-AUTH-01:C2", "TR-AUTH-02:C2", "TR-AUTH-03:C2", "TR-AUTH-03:C3", "TR-AUTH-04:C2", "TR-AUTH-05:C8")) {
            assertTrue(ids.contains(expected), expected + " beklenir: " + ids);
        }
        assertFalse(ids.contains("TR-AI-05:C4"), "Dış sağlayıcının modeli için bütünlük adayı beklenmez");
        assertFalse(ids.contains("TR-AUTH-01:C3"), "Giriş yapmayan serviste deneme saldırısı adayı beklenmez");
    }

    @Test
    void domainRulesStaySilentWithoutSignal() {
        List<Component> comps = List.of(
                comp("C1", "Randevu API", ComponentType.API, Zone.INTERNAL, AuthMethod.UNKNOWN),
                comp("C2", "SMS Servisi", ComponentType.THIRD_PARTY_SYSTEM, Zone.THIRD_PARTY, AuthMethod.API_KEY),
                comp("C3", "Mail Servisi", ComponentType.SERVICE, Zone.INTERNAL, AuthMethod.UNKNOWN),
                comp("C4", "Limit Servisi", ComponentType.SERVICE, Zone.INTERNAL, AuthMethod.UNKNOWN));
        assertEquals(List.of(), candidateIds(comps, List.of(), Map.of("usesAi", false, "payment", false)));
    }

    @Test
    void intakeAnswerIsFallbackWhenNoNameMatches() {
        List<Component> comps = List.of(
                comp("C1", "Yanıt Servisi", ComponentType.SERVICE, Zone.INTERNAL, AuthMethod.UNKNOWN),
                comp("C2", "Kayıt Veritabanı", ComponentType.DATABASE, Zone.INTERNAL, AuthMethod.UNKNOWN));
        List<String> ids = candidateIds(comps, List.of(), Map.of("usesAi", true));
        assertTrue(ids.contains("TR-AI-01:C1"), ids.toString());
        assertFalse(ids.contains("TR-AI-01:C2"), "Veri deposu yedek adaya girmez");
        assertFalse(ids.stream().anyMatch(i -> i.startsWith("TR-PAY")), ids.toString());
    }

    @Test
    void factsExposeRelatedDataClasses() {
        SystemModel model = bankingModel();
        Map<String, Object> f = Facts.forFlow(model, model.flow("F2").orElseThrow(), null);
        assertEquals("DATA_FLOW", f.get("element.kind"));
        assertTrue(((List<?>) f.get("element.relatedDataClasses")).contains("FINANCIAL"));
        assertEquals("DATABASE", f.get("target.type"));
    }
}

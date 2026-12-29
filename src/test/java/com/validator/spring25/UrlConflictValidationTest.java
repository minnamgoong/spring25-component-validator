package com.validator.spring25;

import com.validator.spring25.config.ValidatorConfig;
import com.validator.spring25.model.Severity;
import com.validator.spring25.model.ValidationIssue;
import com.validator.spring25.rules.BaselineFilter;
import com.validator.spring25.rules.UrlConflictRules;
import com.validator.spring25.rules.ValidationEngine;
import com.validator.spring25.vfs.WarInputArchive;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.objectweb.asm.Opcodes;

import java.io.File;

import static org.junit.Assert.*;

public class UrlConflictValidationTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void testU001CrossControllerSameUrlDifferentHttpMethodsIsErrorInSpring25Strict() throws Exception {
        byte[] ctrlA = TestWarBuilder.ClassSpec.controller("com/app/web/UserReadController")
                .addHandlerMethod("getUsers", "()V", 14, new String[]{"/api/users"}, new String[]{"GET"}, null)
                .toBytes();
        byte[] ctrlB = TestWarBuilder.ClassSpec.controller("com/app/web/UserWriteController")
                .addHandlerMethod("createUser", "()V", 22, new String[]{"/api/users"}, new String[]{"POST"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addCleanSpringXmls("com.app")
                .addClass("com/app/web/UserReadController", ctrlA)
                .addClass("com/app/web/UserWriteController", ctrlB)
                .buildWar(tmp.newFile("u001.war"));

        // Spring 2.5 strict: DefaultAnnotationHandlerMapping rejects same URL across different beans even if GET vs POST
        ValidatorConfig strictCfg = new ValidatorConfig();
        strictCfg.setMappingMode(UrlConflictRules.MappingMode.SPRING_2_5_STRICT);
        ValidationEngine.ValidationResult strictResult = runValidator(war, strictCfg);
        assertTrue(hasRule(strictResult, UrlConflictRules.U001, Severity.ERROR));

        // Spring 3.1 compat mode: GET vs POST across controllers is allowed
        ValidatorConfig compatCfg = new ValidatorConfig();
        compatCfg.setMappingMode(UrlConflictRules.MappingMode.SPRING_3_1_COMPAT);
        ValidationEngine.ValidationResult compatResult = runValidator(war, compatCfg);
        assertFalse(hasRule(compatResult, UrlConflictRules.U001, Severity.ERROR));
    }

    @Test
    public void testU002SameControllerMethodAndParamsDisambiguation() throws Exception {
        byte[] ctrl = TestWarBuilder.ClassSpec.controller("com/app/web/OrderController")
                // Valid: same URL, different HTTP methods
                .addHandlerMethod("getOrder", "()V", 10, new String[]{"/api/orders"}, new String[]{"GET"}, null)
                .addHandlerMethod("postOrder", "()V", 15, new String[]{"/api/orders"}, new String[]{"POST"}, null)
                // Valid: same URL & method, mutually exclusive params
                .addHandlerMethod("actionAdd", "()V", 20, new String[]{"/api/action"}, new String[]{"POST"}, new String[]{"op=add"})
                .addHandlerMethod("actionDel", "()V", 25, new String[]{"/api/action"}, new String[]{"POST"}, new String[]{"op=del"})
                // Invalid: same URL, ALL overlaps GET!
                .addHandlerMethod("conflict1", "()V", 30, new String[]{"/api/dup"}, new String[]{"GET"}, null)
                .addHandlerMethod("conflict2", "()V", 35, new String[]{"/api/dup"}, null, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addCleanSpringXmls("com.app")
                .addClass("com/app/web/OrderController", ctrl)
                .buildWar(tmp.newFile("u002.war"));

        ValidationEngine.ValidationResult result = runValidator(war, new ValidatorConfig());
        assertEquals(1, countRule(result, UrlConflictRules.U002));
        assertTrue(hasRule(result, UrlConflictRules.U002, Severity.ERROR));
    }

    @Test
    public void testU003TrailingSlashAndSuffixPatternCollision() throws Exception {
        byte[] ctrl = TestWarBuilder.ClassSpec.controller("com/app/web/ItemController")
                .addHandlerMethod("m1", "()V", 10, new String[]{"/api/items"}, new String[]{"GET"}, null)
                .addHandlerMethod("m2", "()V", 15, new String[]{"/api/items/"}, new String[]{"GET"}, null)
                .addHandlerMethod("m3", "()V", 20, new String[]{"/api/items.json"}, new String[]{"GET"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addCleanSpringXmls("com.app")
                .addClass("com/app/web/ItemController", ctrl)
                .buildWar(tmp.newFile("u003.war"));

        ValidationEngine.ValidationResult result = runValidator(war, new ValidatorConfig());
        assertEquals(2, countRule(result, UrlConflictRules.U003));
    }

    @Test
    public void testU004AndU005TemplateAndAmbiguousWildcard() throws Exception {
        byte[] ctrl = TestWarBuilder.ClassSpec.controller("com/app/web/WildcardController")
                // U004: structurally equivalent template vars
                .addHandlerMethod("t1", "()V", 10, new String[]{"/api/users/{id}"}, new String[]{"GET"}, null)
                .addHandlerMethod("t2", "()V", 15, new String[]{"/api/users/{userId}"}, new String[]{"GET"}, null)
                // U005: genuinely ambiguous cross-overlapping wildcards
                .addHandlerMethod("w1", "()V", 20, new String[]{"/api/*/detail"}, new String[]{"GET"}, null)
                .addHandlerMethod("w2", "()V", 25, new String[]{"/api/order/*"}, new String[]{"GET"}, null)
                // Valid: literal beats wildcard (NOT ambiguous)
                .addHandlerMethod("w3", "()V", 30, new String[]{"/v2/fixed/*"}, new String[]{"GET"}, null)
                .addHandlerMethod("w4", "()V", 35, new String[]{"/v2/fixed/profile"}, new String[]{"GET"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addCleanSpringXmls("com.app")
                .addClass("com/app/web/WildcardController", ctrl)
                .buildWar(tmp.newFile("u004-u005.war"));

        ValidationEngine.ValidationResult result = runValidator(war, new ValidatorConfig());
        assertTrue(hasRule(result, UrlConflictRules.U004, Severity.ERROR));
        assertEquals(1, countRule(result, UrlConflictRules.U005));
    }

    @Test
    public void testBridgeMethodsAndAbstractSuperclassInheritanceNoFalsePositives() throws Exception {
        byte[] baseCtrl = new TestWarBuilder.ClassSpec("com/app/web/AbstractBaseController",
                Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, null, "AbstractBaseController.java")
                .classRequestMapping(new String[]{"/api/v1"}, null, null)
                .addHandlerMethod("health", "()V", 12, new String[]{"/health"}, new String[]{"GET"}, null)
                .toBytes();

        byte[] concreteCtrl = new TestWarBuilder.ClassSpec("com/app/web/ConcreteController",
                Opcodes.ACC_PUBLIC, "com/app/web/AbstractBaseController", "ConcreteController.java")
                .annotateController(null)
                .addHandlerMethod("getData", "()V", 20, new String[]{"/data"}, new String[]{"GET"}, null)
                // Simulated javac synthetic bridge method with identical @RequestMapping
                .addHandlerMethodWithAccess(Opcodes.ACC_PUBLIC | Opcodes.ACC_BRIDGE | Opcodes.ACC_SYNTHETIC,
                        "getData", "()Ljava/lang/Object;", 1, new String[]{"/data"}, new String[]{"GET"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addCleanSpringXmls("com.app")
                .addClass("com/app/web/AbstractBaseController", baseCtrl)
                .addClass("com/app/web/ConcreteController", concreteCtrl)
                .buildWar(tmp.newFile("inherit-bridge.war"));

        ValidationEngine.ValidationResult result = runValidator(war, new ValidatorConfig());
        assertEquals(0, result.getIssues().size());
        assertEquals(1, result.getControllerCount());
        assertEquals(2, result.getEndpointCount()); // /api/v1/health + /api/v1/data
    }

    @Test
    public void testMultipleDispatcherServletsWithDifferentPrefixesDoNotCollide() throws Exception {
        byte[] apiCtrl = TestWarBuilder.ClassSpec.controller("com/app/api/StatusController")
                .addHandlerMethod("status", "()V", 10, new String[]{"/status"}, new String[]{"GET"}, null)
                .toBytes();
        byte[] adminCtrl = TestWarBuilder.ClassSpec.controller("com/app/admin/AdminStatusController")
                .addHandlerMethod("status", "()V", 10, new String[]{"/status"}, new String[]{"GET"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addText("WEB-INF/web.xml",
                        "<web-app>\n"
                        + "  <servlet><servlet-name>api</servlet-name>"
                        + "    <servlet-class>org.springframework.web.servlet.DispatcherServlet</servlet-class></servlet>\n"
                        + "  <servlet-mapping><servlet-name>api</servlet-name><url-pattern>/api/*</url-pattern></servlet-mapping>\n"
                        + "  <servlet><servlet-name>admin</servlet-name>"
                        + "    <servlet-class>org.springframework.web.servlet.DispatcherServlet</servlet-class></servlet>\n"
                        + "  <servlet-mapping><servlet-name>admin</servlet-name><url-pattern>/admin/*</url-pattern></servlet-mapping>\n"
                        + "</web-app>")
                .addText("WEB-INF/api-servlet.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">"
                        + "<context:component-scan base-package=\"com.app.api\"/></beans>")
                .addText("WEB-INF/admin-servlet.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">"
                        + "<context:component-scan base-package=\"com.app.admin\"/></beans>")
                .addClass("com/app/api/StatusController", apiCtrl)
                .addClass("com/app/admin/AdminStatusController", adminCtrl)
                .buildWar(tmp.newFile("multi-servlet.war"));

        ValidationEngine.ValidationResult result = runValidator(war, new ValidatorConfig());
        assertEquals(0, result.getIssues().size());
    }

    private ValidationEngine.ValidationResult runValidator(File warFile, ValidatorConfig config) throws Exception {
        try (WarInputArchive archive = new WarInputArchive(warFile)) {
            return new ValidationEngine(config, BaselineFilter.empty()).validate(archive);
        }
    }

    private boolean hasRule(ValidationEngine.ValidationResult result, String ruleId, Severity severity) {
        for (ValidationIssue issue : result.getIssues()) {
            if (ruleId.equals(issue.getRuleId()) && issue.getSeverity() == severity) {
                return true;
            }
        }
        return false;
    }

    private int countRule(ValidationEngine.ValidationResult result, String ruleId) {
        int c = 0;
        for (ValidationIssue issue : result.getIssues()) {
            if (ruleId.equals(issue.getRuleId())) c++;
        }
        return c;
    }
}

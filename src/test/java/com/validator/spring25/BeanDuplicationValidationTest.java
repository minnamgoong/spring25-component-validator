package com.validator.spring25;

import com.validator.spring25.config.ValidatorConfig;
import com.validator.spring25.context.ComponentScanEvaluator;
import com.validator.spring25.model.Severity;
import com.validator.spring25.model.ValidationIssue;
import com.validator.spring25.rules.BaselineFilter;
import com.validator.spring25.rules.BeanDuplicationRules;
import com.validator.spring25.rules.ValidationEngine;
import com.validator.spring25.vfs.WarInputArchive;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.objectweb.asm.Opcodes;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class BeanDuplicationValidationTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void testSpringDefaultBeanNamingRules() {
        assertEquals("userController", ComponentScanEvaluator.defaultSpringBeanName("com.app.UserController"));
        assertEquals("URLController", ComponentScanEvaluator.defaultSpringBeanName("com.app.URLController"));
        assertEquals("AController", ComponentScanEvaluator.defaultSpringBeanName("com.app.AController"));
        assertEquals("appController", ComponentScanEvaluator.defaultSpringBeanName("com.app.AppController"));
        assertEquals("outer.Inner", ComponentScanEvaluator.defaultSpringBeanName("com.app.Outer$Inner"));
    }

    @Test
    public void testCleanWarPassesWithZeroIssues() throws Exception {
        byte[] userCtrl = TestWarBuilder.ClassSpec.controller("com/app/web/UserController")
                .classRequestMapping(new String[]{"/api/users"}, null, null)
                .addHandlerMethod("list", "()V", 20, new String[]{"/list"}, new String[]{"GET"}, null)
                .addHandlerMethod("create", "()V", 30, new String[]{"/create"}, new String[]{"POST"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addCleanSpringXmls("com.app")
                .addClass("com/app/web/UserController", userCtrl)
                .buildWar(tmp.newFile("clean.war"));

        ValidationEngine.ValidationResult result = runValidator(war, new ValidatorConfig());
        assertEquals(0, result.getIssues().size());
        assertEquals(1, result.getControllerCount());
        assertEquals(2, result.getEndpointCount());
    }

    @Test
    public void testB001DuplicateDefaultBeanNameAcrossPackages() throws Exception {
        byte[] ctrlA = TestWarBuilder.ClassSpec.controller("com/app/order/UserController")
                .addHandlerMethod("a", "()V", 15, new String[]{"/order/users"}, new String[]{"GET"}, null)
                .toBytes();
        byte[] ctrlB = TestWarBuilder.ClassSpec.controller("com/app/member/UserController")
                .addHandlerMethod("b", "()V", 25, new String[]{"/member/users"}, new String[]{"GET"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addCleanSpringXmls("com.app")
                .addClass("com/app/order/UserController", ctrlA)
                .addClass("com/app/member/UserController", ctrlB)
                .buildWar(tmp.newFile("dup-bean.war"));

        ValidationEngine.ValidationResult result = runValidator(war, new ValidatorConfig());
        assertTrue(hasRule(result, BeanDuplicationRules.B001, Severity.ERROR));
    }

    @Test
    public void testB001DuplicateExplicitNameBetweenControllerAndService() throws Exception {
        byte[] ctrl = new TestWarBuilder.ClassSpec("com/app/web/OrderController", Opcodes.ACC_PUBLIC, null, "OrderController.java")
                .annotateController("orderBean")
                .addHandlerMethod("get", "()V", 12, new String[]{"/orders"}, new String[]{"GET"}, null)
                .toBytes();
        byte[] svc = new TestWarBuilder.ClassSpec("com/app/service/OrderService", Opcodes.ACC_PUBLIC, null, "OrderService.java")
                .annotateService("orderBean")
                .toBytes();

        // Single servlet scanning all stereotypes (use-default-filters=true)
        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addText("WEB-INF/applicationContext.xml", "<beans/>")
                .addText("WEB-INF/api-servlet.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">"
                        + "<context:component-scan base-package=\"com.app\"/>"
                        + "</beans>")
                .addClass("com/app/web/OrderController", ctrl)
                .addClass("com/app/service/OrderService", svc)
                .buildWar(tmp.newFile("dup-explicit.war"));

        ValidationEngine.ValidationResult result = runValidator(war, new ValidatorConfig());
        assertTrue(hasRule(result, BeanDuplicationRules.B001, Severity.ERROR));
    }

    @Test
    public void testB002RootAndServletDoubleRegistration() throws Exception {
        byte[] ctrl = TestWarBuilder.ClassSpec.controller("com/app/web/ProductController")
                .addHandlerMethod("list", "()V", 18, new String[]{"/products"}, new String[]{"GET"}, null)
                .toBytes();

        // Root context forgets <context:exclude-filter> for @Controller!
        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addText("WEB-INF/applicationContext.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">"
                        + "<context:component-scan base-package=\"com.app\"/>"
                        + "</beans>")
                .addText("WEB-INF/api-servlet.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">"
                        + "<context:component-scan base-package=\"com.app\"/>"
                        + "</beans>")
                .addClass("com/app/web/ProductController", ctrl)
                .buildWar(tmp.newFile("double-scan.war"));

        ValidationEngine.ValidationResult result = runValidator(war, new ValidatorConfig());
        assertTrue(hasRule(result, BeanDuplicationRules.B002, Severity.ERROR));
    }

    @Test
    public void testB003InconsistentStereotypeNames() throws Exception {
        byte[] ctrl = new TestWarBuilder.ClassSpec("com/app/web/WeirdController", Opcodes.ACC_PUBLIC, null, "WeirdController.java")
                .annotateController("nameA")
                .annotateComponent("nameB")
                .addHandlerMethod("ping", "()V", 10, new String[]{"/ping"}, new String[]{"GET"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addCleanSpringXmls("com.app")
                .addClass("com/app/web/WeirdController", ctrl)
                .buildWar(tmp.newFile("inconsistent.war"));

        ValidationEngine.ValidationResult result = runValidator(war, new ValidatorConfig());
        assertTrue(hasRule(result, BeanDuplicationRules.B003, Severity.ERROR));
    }

    @Test
    public void testB004DuplicateClassInClassesAndLibJar() throws Exception {
        byte[] ctrl = TestWarBuilder.ClassSpec.controller("com/app/web/SharedController")
                .addHandlerMethod("ping", "()V", 10, new String[]{"/shared"}, new String[]{"GET"}, null)
                .toBytes();

        Map<String, byte[]> jarEntries = new LinkedHashMap<String, byte[]>();
        jarEntries.put("com/app/web/SharedController.class", ctrl);

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addCleanSpringXmls("com.app")
                .addClass("com/app/web/SharedController", ctrl)
                .addJar("legacy-common.jar", jarEntries)
                .buildWar(tmp.newFile("dup-jar.war"));

        ValidationEngine.ValidationResult result = runValidator(war, new ValidatorConfig());
        assertTrue(hasRule(result, BeanDuplicationRules.B004, Severity.WARN));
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
}

package com.validator.spring25;

import com.validator.spring25.cli.Main;
import com.validator.spring25.config.ValidatorConfig;
import com.validator.spring25.model.Severity;
import com.validator.spring25.model.ValidationIssue;
import com.validator.spring25.rules.BaselineFilter;
import com.validator.spring25.rules.BeanDuplicationRules;
import com.validator.spring25.rules.MissingUrlRules;
import com.validator.spring25.rules.UrlConflictRules;
import com.validator.spring25.rules.ValidationEngine;
import com.validator.spring25.vfs.DirectoryInputArchive;
import com.validator.spring25.vfs.WarInputArchive;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Regression tests for all 11 bugs discovered during full codebase audit.
 */
public class AuditRegressionTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void test1WildcardBasePackageScan() throws Exception {
        byte[] orderCtrl = TestWarBuilder.ClassSpec.controller("com/app/order/web/OrderController")
                .addHandlerMethod("list", "()V", 10, new String[]{"/shared"}, new String[]{"GET"}, null)
                .toBytes();
        byte[] memberCtrl = TestWarBuilder.ClassSpec.controller("com/app/member/web/MemberController")
                .addHandlerMethod("list", "()V", 12, new String[]{"/shared"}, new String[]{"POST"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addText("WEB-INF/applicationContext.xml", "<beans/>")
                .addText("WEB-INF/api-servlet.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">"
                        + "<context:component-scan base-package=\"com.app.*.web\"/>"
                        + "</beans>")
                .addClass("com/app/order/web/OrderController", orderCtrl)
                .addClass("com/app/member/web/MemberController", memberCtrl)
                .buildWar(tmp.newFile("wildcard-pkg.war"));

        ValidationEngine.ValidationResult result = validateWar(war);
        assertEquals(2, result.getControllerCount());
        assertTrue(hasRule(result, UrlConflictRules.U001, Severity.ERROR));
    }

    @Test
    public void test2AspectjExcludeFilterDoubleDotMultiLevelSubpackage() throws Exception {
        byte[] legacyCtrl = TestWarBuilder.ClassSpec.controller("com/app/a/b/c/OldLegacyController")
                .toBytes(); // No URL; would trigger M001 if mistakenly scanned
        byte[] activeCtrl = TestWarBuilder.ClassSpec.controller("com/app/a/b/ActiveController")
                .addHandlerMethod("ok", "()V", 10, new String[]{"/ok"}, new String[]{"GET"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addText("WEB-INF/applicationContext.xml", "<beans/>")
                .addText("WEB-INF/api-servlet.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">"
                        + "<context:component-scan base-package=\"com.app\">"
                        + "  <context:exclude-filter type=\"aspectj\" expression=\"com.app..*LegacyController\"/>"
                        + "</context:component-scan></beans>")
                .addClass("com/app/a/b/c/OldLegacyController", legacyCtrl)
                .addClass("com/app/a/b/ActiveController", activeCtrl)
                .buildWar(tmp.newFile("aspectj-filter.war"));

        ValidationEngine.ValidationResult result = validateWar(war);
        assertEquals(1, result.getControllerCount());
        assertFalse(hasRule(result, MissingUrlRules.M001, Severity.ERROR));
    }

    @Test
    public void test3CovariantReturnTypeOverrideDoesNotCauseFalseU002() throws Exception {
        byte[] baseCtrl = new TestWarBuilder.ClassSpec("com/app/web/BaseCtrl",
                Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, null, "BaseCtrl.java")
                .addHandlerMethod("getInfo", "()Ljava/lang/Object;", 10, new String[]{"/info"}, new String[]{"GET"}, null)
                .toBytes();

        byte[] subCtrl = new TestWarBuilder.ClassSpec("com/app/web/SubCtrl",
                Opcodes.ACC_PUBLIC, "com/app/web/BaseCtrl", "SubCtrl.java")
                .annotateController(null)
                // Covariant narrowed return type String instead of Object
                .addHandlerMethod("getInfo", "()Ljava/lang/String;", 20, new String[]{"/info"}, new String[]{"GET"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addCleanSpringXmls("com.app")
                .addClass("com/app/web/BaseCtrl", baseCtrl)
                .addClass("com/app/web/SubCtrl", subCtrl)
                .buildWar(tmp.newFile("covariant.war"));

        ValidationEngine.ValidationResult result = validateWar(war);
        assertEquals(0, result.getIssues().size());
        assertEquals(1, result.getEndpointCount());
    }

    @Test
    public void test4MultipleAnonymousXmlBeansDoNotTriggerFalseB001() throws Exception {
        byte[] ctrl = TestWarBuilder.ClassSpec.controller("com/app/web/HomeController")
                .addHandlerMethod("home", "()V", 10, new String[]{"/home"}, new String[]{"GET"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addText("WEB-INF/applicationContext.xml", "<beans/>")
                .addText("WEB-INF/api-servlet.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">\n"
                        + "  <context:component-scan base-package=\"com.app\"/>\n"
                        + "  <bean class=\"org.springframework.web.servlet.view.InternalResourceViewResolver\"/>\n"
                        + "  <bean class=\"org.springframework.web.servlet.view.InternalResourceViewResolver\"/>\n"
                        + "</beans>")
                .addClass("com/app/web/HomeController", ctrl)
                .buildWar(tmp.newFile("anon-beans.war"));

        ValidationEngine.ValidationResult result = validateWar(war);
        assertEquals(0, result.getIssues().size());
    }

    @Test
    public void test5CrossServletDifferentExtensionsDoNotFalseCollide() throws Exception {
        byte[] doCtrl = TestWarBuilder.ClassSpec.controller("com/app/doapp/UserDoController")
                .addHandlerMethod("users", "()V", 10, new String[]{"/users"}, new String[]{"GET"}, null)
                .toBytes();
        byte[] apiCtrl = TestWarBuilder.ClassSpec.controller("com/app/apiapp/UserApiController")
                .addHandlerMethod("users", "()V", 10, new String[]{"/users"}, new String[]{"GET"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addText("WEB-INF/web.xml",
                        "<web-app>\n"
                        + "  <servlet><servlet-name>doServlet</servlet-name>"
                        + "    <servlet-class>org.springframework.web.servlet.DispatcherServlet</servlet-class></servlet>\n"
                        + "  <servlet-mapping><servlet-name>doServlet</servlet-name><url-pattern>*.do</url-pattern></servlet-mapping>\n"
                        + "  <servlet><servlet-name>apiServlet</servlet-name>"
                        + "    <servlet-class>org.springframework.web.servlet.DispatcherServlet</servlet-class></servlet>\n"
                        + "  <servlet-mapping><servlet-name>apiServlet</servlet-name><url-pattern>*.api</url-pattern></servlet-mapping>\n"
                        + "</web-app>")
                .addText("WEB-INF/doServlet-servlet.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">"
                        + "<context:component-scan base-package=\"com.app.doapp\"/></beans>")
                .addText("WEB-INF/apiServlet-servlet.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">"
                        + "<context:component-scan base-package=\"com.app.apiapp\"/></beans>")
                .addClass("com/app/doapp/UserDoController", doCtrl)
                .addClass("com/app/apiapp/UserApiController", apiCtrl)
                .buildWar(tmp.newFile("ext-servlets.war"));

        ValidationEngine.ValidationResult result = validateWar(war);
        assertEquals(0, result.getIssues().size());
    }

    @Test
    public void test6RootOnlyControllerReportedAsM005() throws Exception {
        byte[] ctrl = TestWarBuilder.ClassSpec.controller("com/app/web/RootOnlyController")
                .addHandlerMethod("ping", "()V", 10, new String[]{"/ping"}, new String[]{"GET"}, null)
                .toBytes();

        // Root scans com.app (no exclude), Servlet scans com.other (misses com.app!)
        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addText("WEB-INF/applicationContext.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">"
                        + "<context:component-scan base-package=\"com.app\"/></beans>")
                .addText("WEB-INF/api-servlet.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">"
                        + "<context:component-scan base-package=\"com.other\"/></beans>")
                .addClass("com/app/web/RootOnlyController", ctrl)
                .buildWar(tmp.newFile("root-only.war"));

        ValidationEngine.ValidationResult result = validateWar(war);
        assertTrue(hasRule(result, MissingUrlRules.M005, Severity.WARN));
        boolean mentionsRootOnly = false;
        for (ValidationIssue i : result.getIssues()) {
            if (MissingUrlRules.M005.equals(i.getRuleId()) && i.getMessage().contains("ONLY in Root context")) {
                mentionsRootOnly = true;
            }
        }
        assertTrue(mentionsRootOnly);
    }

    @Test
    public void test7DirectoryArchiveDeduplicatesOverlappingLibDir() throws Exception {
        byte[] ctrl = TestWarBuilder.ClassSpec.controller("com/app/web/LibController")
                .addHandlerMethod("ok", "()V", 10, new String[]{"/lib-ok"}, new String[]{"GET"}, null)
                .toBytes();
        Map<String, byte[]> jarEntries = new LinkedHashMap<String, byte[]>();
        jarEntries.put("com/app/web/LibController.class", ctrl);

        File exploded = new TestWarBuilder()
                .addStandardWebXml()
                .addCleanSpringXmls("com.app")
                .addJar("common-web.jar", jarEntries)
                .buildExplodedDir(tmp.newFolder("dedupe-lib"));

        File webInf = new File(exploded, "WEB-INF");
        File webInfLib = new File(webInf, "lib");

        try (DirectoryInputArchive archive = DirectoryInputArchive.fromSeparateDirs(
                Collections.<File>emptyList(), Collections.<File>emptyList(),
                webInf, Collections.singletonList(webInfLib))) {
            ValidationEngine.ValidationResult result =
                    new ValidationEngine(new ValidatorConfig(), BaselineFilter.empty()).validate(archive);
            assertFalse(hasRule(result, BeanDuplicationRules.B004, Severity.WARN));
            assertEquals(1, result.getControllerCount());
        }
    }

    @Test
    public void test8MultiReleaseJarModuleInfoAndCorruptJarHandledSafely() throws Exception {
        byte[] ctrl = TestWarBuilder.ClassSpec.controller("com/app/web/SafeController")
                .addHandlerMethod("ok", "()V", 10, new String[]{"/safe"}, new String[]{"GET"}, null)
                .toBytes();

        // Synthesize a module-info.class (ACC_MODULE) and a META-INF/versions/11 class
        ClassWriter modCw = new ClassWriter(0);
        modCw.visit(Opcodes.V9, Opcodes.ACC_MODULE, "module-info", null, null, null);
        modCw.visitEnd();

        Map<String, byte[]> mrJar = new LinkedHashMap<String, byte[]>();
        mrJar.put("module-info.class", modCw.toByteArray());
        mrJar.put("META-INF/versions/11/com/app/web/SafeController.class", ctrl);

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addCleanSpringXmls("com.app")
                .addClass("com/app/web/SafeController", ctrl)
                .addJar("multi-release.jar", mrJar)
                .addText("WEB-INF/lib/corrupted.jar", "NOT A VALID ZIP FILE")
                .buildWar(tmp.newFile("mr-corrupt.war"));

        ValidationEngine.ValidationResult result = validateWar(war);
        assertEquals(0, result.getIssues().size());
        assertEquals(1, result.getControllerCount());
    }

    @Test
    public void test9NamespacePrefixedHandlerMappingUseDefaultSuffixPatternFalse() throws Exception {
        byte[] ctrl = TestWarBuilder.ClassSpec.controller("com/app/web/SuffixController")
                .addHandlerMethod("a", "()V", 10, new String[]{"/items"}, new String[]{"GET"}, null)
                .addHandlerMethod("b", "()V", 15, new String[]{"/items.json"}, new String[]{"GET"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addText("WEB-INF/applicationContext.xml", "<beans/>")
                .addText("WEB-INF/api-servlet.xml",
                        "<b:beans xmlns:b=\"http://www.springframework.org/schema/beans\"\n"
                        + "         xmlns:context=\"http://www.springframework.org/schema/context\">\n"
                        + "  <context:component-scan base-package=\"com.app\"/>\n"
                        + "  <b:bean class=\"org.springframework.web.servlet.mvc.annotation.DefaultAnnotationHandlerMapping\">\n"
                        + "    <b:property name=\"useDefaultSuffixPattern\"><b:value>false</b:value></b:property>\n"
                        + "  </b:bean>\n"
                        + "</b:beans>")
                .addClass("com/app/web/SuffixController", ctrl)
                .buildWar(tmp.newFile("ns-suffix.war"));

        ValidationEngine.ValidationResult result = validateWar(war);
        assertFalse(hasRule(result, UrlConflictRules.U003, Severity.WARN));
    }

    @Test
    public void test10MissingConfigFileFailsFastAndMissingXmlShowsWarning() throws Exception {
        File war = new TestWarBuilder()
                .addStandardWebXml()
                // Intentionally omit WEB-INF/api-servlet.xml!
                .addText("WEB-INF/applicationContext.xml", "<beans/>")
                .buildWar(tmp.newFile("missing-xml.war"));

        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();

        // Non-existent --config must return exit code 2
        int badCfgCode = Main.run(new String[]{
                "--war", war.getAbsolutePath(),
                "--config", new File(tmp.getRoot(), "does-not-exist.yml").getAbsolutePath()
        }, new PrintStream(outBuf), new PrintStream(errBuf));
        assertEquals(2, badCfgCode);

        // Missing Spring XML must print [Config Warnings] even without --verbose
        outBuf.reset();
        errBuf.reset();
        int code = Main.run(new String[]{
                "--war", war.getAbsolutePath(),
                "--no-color"
        }, new PrintStream(outBuf), new PrintStream(errBuf));
        assertEquals(0, code);
        assertTrue(outBuf.toString().contains("[Config Warnings]"));
        assertTrue(outBuf.toString().contains("api-servlet.xml"));
    }

    @Test
    public void test11NonControllerXmlBeanOverrideAndSameIdNameDoNotTriggerFalseB001() throws Exception {
        byte[] ctrl = TestWarBuilder.ClassSpec.controller("com/app/web/PingController")
                .addHandlerMethod("ping", "()V", 10, new String[]{"/ping"}, new String[]{"GET"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addText("WEB-INF/applicationContext.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">\n"
                        + "  <context:component-scan base-package=\"com.app\">\n"
                        + "    <context:exclude-filter type=\"annotation\" expression=\"org.springframework.stereotype.Controller\"/>\n"
                        + "  </context:component-scan>\n"
                        + "  <bean id=\"remoteSvc\" class=\"org.springframework.remoting.rmi.RmiProxyFactoryBean\"/>\n"
                        + "  <bean id=\"remoteSvc\" class=\"org.springframework.remoting.rmi.RmiProxyFactoryBean\"/>\n"
                        + "  <bean id=\"sameAlias\" name=\"sameAlias\" class=\"org.springframework.remoting.rmi.RmiProxyFactoryBean\"/>\n"
                        + "</beans>")
                .addText("WEB-INF/api-servlet.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">\n"
                        + "  <context:component-scan base-package=\"com.app\" use-default-filters=\"false\">\n"
                        + "    <context:include-filter type=\"annotation\" expression=\"org.springframework.stereotype.Controller\"/>\n"
                        + "  </context:component-scan>\n"
                        + "</beans>")
                .addClass("com/app/web/PingController", ctrl)
                .buildWar(tmp.newFile("xml-override.war"));

        ValidationEngine.ValidationResult result = validateWar(war);
        assertEquals(0, result.getIssues().size());
    }

    private ValidationEngine.ValidationResult validateWar(File war) throws Exception {
        try (WarInputArchive archive = new WarInputArchive(war)) {
            return new ValidationEngine(new ValidatorConfig(), BaselineFilter.empty()).validate(archive);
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

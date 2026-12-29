package com.validator.spring25;

import com.validator.spring25.cli.Main;
import com.validator.spring25.config.ValidatorConfig;
import com.validator.spring25.model.Severity;
import com.validator.spring25.model.ValidationIssue;
import com.validator.spring25.rules.BaselineFilter;
import com.validator.spring25.rules.MissingUrlRules;
import com.validator.spring25.rules.ValidationEngine;
import com.validator.spring25.vfs.WarInputArchive;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.objectweb.asm.Opcodes;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

public class MissingUrlAndCliTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void testMissingAndMalformedUrlRulesM001ToM006() throws Exception {
        // M001: Controller with no @RequestMapping at all
        byte[] emptyCtrl = TestWarBuilder.ClassSpec.controller("com/app/web/EmptyController")
                .addPlainMethod(Opcodes.ACC_PUBLIC, "helper", "()V", 10, null)
                .toBytes();

        // M002: Method has @RequestMapping(method=GET) without value and class has no URL
        byte[] blankMethodCtrl = TestWarBuilder.ClassSpec.controller("com/app/web/BlankMappingController")
                .addHandlerMethod("noPath", "()V", 15, null, new String[]{"GET"}, null)
                .addHandlerMethod("blankPath", "()V", 20, new String[]{"  "}, new String[]{"POST"}, null)
                .toBytes();

        // M003: Class has @RequestMapping("/orphan") but zero @RequestMapping methods
        byte[] classOnlyCtrl = TestWarBuilder.ClassSpec.controller("com/app/web/ClassOnlyController")
                .classRequestMapping(new String[]{"/orphan"}, null, null)
                .toBytes();

        // M004 & M006: Valid endpoint + unmapped public method + malformed URL + ignored setter/@InitBinder
        byte[] mixedCtrl = TestWarBuilder.ClassSpec.controller("com/app/web/MixedController")
                .addHandlerMethod("good", "()V", 12, new String[]{"/api/good"}, new String[]{"GET"}, null)
                .addHandlerMethod("badUrl", "()V", 18, new String[]{"/api/ has space"}, new String[]{"GET"}, null)
                .addPlainMethod(Opcodes.ACC_PUBLIC, "forgotAnnotation", "()V", 25, null)
                .addPlainMethod(Opcodes.ACC_PUBLIC, "setOrderService", "()V", 30, null)
                .addPlainMethod(Opcodes.ACC_PUBLIC, "initBinder", "()V", 35, TestWarBuilder.INIT_BINDER_DESC)
                .toBytes();

        // M005: Unscanned controller placed outside base-package ("com.other")
        byte[] unscannedCtrl = TestWarBuilder.ClassSpec.controller("com/other/LostController")
                .addHandlerMethod("lost", "()V", 10, new String[]{"/lost"}, new String[]{"GET"}, null)
                .toBytes();

        File war = new TestWarBuilder()
                .addStandardWebXml()
                .addCleanSpringXmls("com.app")
                .addClass("com/app/web/EmptyController", emptyCtrl)
                .addClass("com/app/web/BlankMappingController", blankMethodCtrl)
                .addClass("com/app/web/ClassOnlyController", classOnlyCtrl)
                .addClass("com/app/web/MixedController", mixedCtrl)
                .addClass("com/other/LostController", unscannedCtrl)
                .buildWar(tmp.newFile("missing-urls.war"));

        ValidationEngine.ValidationResult result;
        try (WarInputArchive archive = new WarInputArchive(war)) {
            result = new ValidationEngine(new ValidatorConfig(), BaselineFilter.empty()).validate(archive);
        }

        assertTrue(hasRule(result, MissingUrlRules.M001, Severity.ERROR));
        assertTrue(hasRule(result, MissingUrlRules.M002, Severity.ERROR));
        assertTrue(hasRule(result, MissingUrlRules.M003, Severity.ERROR));
        assertTrue(hasRule(result, MissingUrlRules.M004, Severity.WARN));
        assertTrue(hasRule(result, MissingUrlRules.M005, Severity.WARN));
        assertTrue(hasRule(result, MissingUrlRules.M006, Severity.WARN));

        // Verify setOrderService & @InitBinder were NOT flagged as M004
        for (ValidationIssue issue : result.getIssues()) {
            if (MissingUrlRules.M004.equals(issue.getRuleId())) {
                assertFalse(issue.getMessage().contains("setOrderService"));
                assertFalse(issue.getMessage().contains("initBinder"));
            }
        }
    }

    @Test
    public void testCliEndToEndBaselineReportsConfigAndDirectoryMode() throws Exception {
        byte[] ctrlA = TestWarBuilder.ClassSpec.controller("com/app/web/AlphaController")
                .addHandlerMethod("dup", "()V", 10, new String[]{"/api/dup"}, new String[]{"GET"}, null)
                .toBytes();
        byte[] ctrlB = TestWarBuilder.ClassSpec.controller("com/app/web/BetaController")
                .addHandlerMethod("dup", "()V", 20, new String[]{"/api/dup"}, new String[]{"POST"}, null)
                .toBytes();

        TestWarBuilder builder = new TestWarBuilder()
                .addStandardWebXml()
                .addText("WEB-INF/applicationContext.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">"
                        + "<context:component-scan base-package=\"${scan.pkg}\">"
                        + "  <context:exclude-filter type=\"annotation\" expression=\"org.springframework.stereotype.Controller\"/>"
                        + "</context:component-scan></beans>")
                .addText("WEB-INF/api-servlet.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">"
                        + "<import resource=\"sub-scan.xml\"/></beans>")
                .addText("WEB-INF/sub-scan.xml",
                        "<beans xmlns:context=\"http://www.springframework.org/schema/context\">"
                        + "<context:component-scan base-package=\"${scan.pkg}\" use-default-filters=\"false\">"
                        + "  <context:include-filter type=\"annotation\" expression=\"org.springframework.stereotype.Controller\"/>"
                        + "</context:component-scan></beans>")
                .addClass("com/app/web/AlphaController", ctrlA)
                .addClass("com/app/web/BetaController", ctrlB);

        File war = builder.buildWar(tmp.newFile("cli-e2e.war"));
        File exploded = builder.buildExplodedDir(tmp.newFolder("exploded-war"));
        File jsonOut = new File(tmp.getRoot(), "report.json");
        File junitOut = new File(tmp.getRoot(), "report.xml");
        File baselineFile = new File(tmp.getRoot(), "baseline.json");

        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();

        // 1. Run CLI on .war with -Dscan.pkg=com.app -> expects FAIL (exit 1) and report files created
        int code1 = Main.run(new String[]{
                "--war", war.getAbsolutePath(),
                "-Dscan.pkg=com.app",
                "--format", "console,json,junit",
                "--json-out", jsonOut.getAbsolutePath(),
                "--junit-out", junitOut.getAbsolutePath(),
                "--generate-baseline", baselineFile.getAbsolutePath(),
                "--no-color", "--verbose"
        }, new PrintStream(outBuf), new PrintStream(errBuf));

        assertEquals(1, code1);
        assertTrue(jsonOut.isFile());
        assertTrue(junitOut.isFile());
        assertTrue(baselineFile.isFile());
        String json = new String(Files.readAllBytes(jsonOut.toPath()), StandardCharsets.UTF_8);
        String junit = new String(Files.readAllBytes(junitOut.toPath()), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"ruleId\": \"U001\""));
        assertTrue(junit.contains("failures=\"1\""));

        // 2. Re-run with --baseline on --classes-dir + --web-inf -> expects PASS (exit 0)
        outBuf.reset();
        int code2 = Main.run(new String[]{
                "--classes-dir", new File(exploded, "WEB-INF/classes").getAbsolutePath(),
                "--web-inf", new File(exploded, "WEB-INF").getAbsolutePath(),
                "-Dscan.pkg=com.app",
                "--baseline", baselineFile.getAbsolutePath(),
                "--no-color"
        }, new PrintStream(outBuf), new PrintStream(errBuf));

        assertEquals(0, code2);
        assertTrue(outBuf.toString().contains("PASS"));
        assertTrue(outBuf.toString().contains("1 baseline issue(s) suppressed"));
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

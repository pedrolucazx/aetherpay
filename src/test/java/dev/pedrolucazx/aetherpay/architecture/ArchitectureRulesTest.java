package dev.pedrolucazx.aetherpay.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

@AnalyzeClasses(packages = ArchitectureRulesTest.ROOT_PACKAGE, importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureRulesTest {

	static final String ROOT_PACKAGE = "dev.pedrolucazx.aetherpay";

	@ArchTest
	static final ArchRule A1_DOMAIN_PURITY = ArchitectureRules.a1(ROOT_PACKAGE);

	@ArchTest
	static final ArchRule A2_DEPENDENCY_DIRECTION = ArchitectureRules.a2(ROOT_PACKAGE);

	@ArchTest
	static final ArchRule A3_MODULE_ISOLATION = ArchitectureRules.a3(ROOT_PACKAGE);

	@ArchTest
	static final ArchRule A4_SIMULATOR_ISOLATION = ArchitectureRules.a4(ROOT_PACKAGE);

	@ArchTest
	static final ArchRule A5_INFRASTRUCTURE_ISOLATION = ArchitectureRules.a5(ROOT_PACKAGE);

	@ArchTest
	static void A6_ROOT_AND_MODULE_SENTINEL(JavaClasses classes) {
		ArchitectureRules.a6(classes, ROOT_PACKAGE);
	}
}

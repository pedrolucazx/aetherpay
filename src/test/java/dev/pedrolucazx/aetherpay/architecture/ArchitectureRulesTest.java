package dev.pedrolucazx.aetherpay.architecture;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Assertions;

import java.util.ArrayList;
import java.util.List;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;

@AnalyzeClasses(packages = ArchitectureRulesTest.ROOT_PACKAGE, importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureRulesTest {

	static final String ROOT_PACKAGE = "dev.pedrolucazx.aetherpay";
	private static final String APPLICATION_CLASS = ROOT_PACKAGE + ".AetherpayApplication";
	private static final List<String> MODULES = List.of(
			"accounting", "payment", "settlement", "fiscal", "infrastructure", "simulator");
	private static final List<String> DOMAIN_MODULES = List.of("accounting", "payment", "settlement", "fiscal");
	private static final String[] FORBIDDEN_DOMAIN_DEPENDENCIES = {
			"org.springframework..",
			"org.apache.ibatis..",
			"org.mybatis..",
			"org.apache.kafka..",
			"com.fasterxml.jackson..",
			"tools.jackson..",
			"jakarta.servlet..",
			"org.springframework.data.redis..",
			"io.lettuce.."
	};

	@ArchTest
	static final ArchRule A1_DOMAIN_PURITY = noClasses()
			.that().resideInAPackage("..domain..")
			.should().dependOnClassesThat().resideInAnyPackage(FORBIDDEN_DOMAIN_DEPENDENCIES)
			.allowEmptyShould(true)
			.because("A1: domain deve ser Java puro, sem frameworks ou adaptadores");

	@ArchTest
	static final ArchRule A2_DEPENDENCY_DIRECTION = layeredArchitecture()
			.consideringOnlyDependenciesInLayers()
			.layer("web").definedBy("..web..")
			.layer("kafka").definedBy("..kafka..")
			.layer("service").definedBy("..service..")
			.layer("repository").definedBy("..repository..")
			.layer("domain").definedBy("..domain..")
			.whereLayer("web").mayNotBeAccessedByAnyLayer()
			.whereLayer("kafka").mayNotBeAccessedByAnyLayer()
			.whereLayer("service").mayOnlyBeAccessedByLayers("web", "kafka")
			.whereLayer("repository").mayOnlyBeAccessedByLayers("service")
			.whereLayer("domain").mayOnlyBeAccessedByLayers("web", "kafka", "service", "repository")
			.allowEmptyShould(true)
			.because("A2: web/kafka -> service -> repository -> domain; service/web/kafka -> domain conforme contrato");

	@ArchTest
	static final ArchRule A3_MODULE_ISOLATION = crossModuleIsolation();

	@ArchTest
	static final ArchRule A4_SIMULATOR_ISOLATION = noClasses()
			.that().resideInAnyPackage(modulePackages(DOMAIN_MODULES, "infrastructure"))
			.should().dependOnClassesThat().resideInAPackage("..simulator..")
			.allowEmptyShould(true)
			.because("A4: modulos de dominio e infrastructure nao podem depender de simulator");

	@ArchTest
	static final ArchRule A5_INFRASTRUCTURE_ISOLATION = noClasses()
			.that().resideInAPackage("..infrastructure..")
			.should().dependOnClassesThat().resideInAnyPackage(modulePackages(DOMAIN_MODULES))
			.allowEmptyShould(true)
			.because("A5: infrastructure nao pode importar modulos de dominio");

	@ArchTest
	static void A6_ROOT_AND_MODULE_SENTINEL(JavaClasses classes) {
		Assertions.assertFalse(classes.isEmpty(), "A6: nenhuma classe analisada em " + ROOT_PACKAGE);

		List<String> classesOutsideKnownModules = classes.stream()
				.map(JavaClass::getName)
				.filter(name -> !name.equals(APPLICATION_CLASS))
				.filter(name -> !belongsToKnownModule(name))
				.toList();

		Assertions.assertTrue(classesOutsideKnownModules.isEmpty(), () ->
				"A6: classes fora dos modulos conhecidos: " + String.join(", ", classesOutsideKnownModules));
	}

	private static ArchRule crossModuleIsolation() {
		List<ArchRule> rules = new ArrayList<>();
		for (String sourceModule : MODULES) {
			for (String targetModule : MODULES) {
				if (sourceModule.equals(targetModule)) {
					continue;
				}
				rules.add(noClasses()
						.that().resideInAPackage(".." + sourceModule + "..")
						.should().dependOnClassesThat().resideInAnyPackage(internalPackagesOf(targetModule))
						.allowEmptyShould(true)
						.because("A3: " + sourceModule + " nao pode acessar internals de " + targetModule));
			}
		}
		return CompositeArchRule.of(rules);
	}

	private static String[] internalPackagesOf(String module) {
		return new String[]{
				".." + module + ".repository..",
				".." + module + ".domain..",
				".." + module + ".web..",
				".." + module + ".kafka.."
		};
	}

	private static String[] modulePackages(List<String> modules, String... additionalModules) {
		return java.util.stream.Stream.concat(modules.stream(), java.util.stream.Stream.of(additionalModules))
				.map(module -> ".." + module + "..")
				.toArray(String[]::new);
	}

	private static boolean belongsToKnownModule(String className) {
		if (!className.startsWith(ROOT_PACKAGE + ".")) {
			return false;
		}
		String relativeName = className.substring(ROOT_PACKAGE.length() + 1);
		String module = relativeName.split("\\.", 2)[0];
		return MODULES.contains(module);
	}
}

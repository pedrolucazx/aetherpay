package dev.pedrolucazx.aetherpay.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Prova permanente de que cada regra A1-A6 realmente falha diante de uma violacao (SC-001). */
class ArchitectureRulesFixturesTest {

	private static final String FIXTURES = ArchitectureRulesTest.class.getPackageName() + ".fixtures";

	private static String root(String fixture) {
		return FIXTURES + "." + fixture;
	}

	private static JavaClasses load(String fixture) {
		JavaClasses classes = new ClassFileImporter().importPackages(root(fixture));
		assertThat(classes).as("fixture %s importado", fixture).isNotEmpty();
		return classes;
	}

	private static void assertRuleFails(String fixture, String id, Function<String, ArchRule> rule) {
		assertThatThrownBy(() -> rule.apply(root(fixture)).check(load(fixture)))
				.isInstanceOf(AssertionError.class)
				.hasMessageContaining(id + ":");
	}

	@Test
	void a1_fails_when_domain_depends_on_spring() {
		assertRuleFails("a1", "A1", ArchitectureRules::a1);
	}

	@Test
	void a2_fails_when_repository_depends_on_service() {
		assertRuleFails("a2", "A2", ArchitectureRules::a2);
	}

	@Test
	void a2_fails_when_web_bypasses_service_to_repository() {
		assertRuleFails("a2b", "A2", ArchitectureRules::a2);
	}

	@Test
	void a3_fails_when_module_uses_internals_of_another_module() {
		assertRuleFails("a3", "A3", ArchitectureRules::a3);
	}

	@Test
	void a4_fails_when_domain_depends_on_simulator() {
		assertRuleFails("a4", "A4", ArchitectureRules::a4);
	}

	@Test
	void a5_fails_when_infrastructure_depends_on_domain_module() {
		assertRuleFails("a5", "A5", ArchitectureRules::a5);
	}

	@Test
	void a6_fails_for_class_outside_known_modules() {
		assertThatThrownBy(() -> ArchitectureRules.a6(load("a6a"), root("a6a")))
				.isInstanceOf(AssertionError.class)
				.hasMessageContaining("A6:")
				.hasMessageContaining("a6a.common.X");
	}

	@Test
	void a6_fails_for_business_class_outside_layers() {
		assertThatThrownBy(() -> ArchitectureRules.a6(load("a6b"), root("a6b")))
				.isInstanceOf(AssertionError.class)
				.hasMessageContaining("A6:")
				.hasMessageContaining("PaymentFacade");
	}

	@Test
	void a6_predicates_on_names() {
		String root = ArchitectureRulesTest.ROOT_PACKAGE;
		assertThat(ArchitectureRules.classesOutsideModules(List.of(root + ".common.X", root + ".AetherpayApplication",
				root + ".payment.domain.Y"), root)).containsExactly(root + ".common.X");
		assertThat(ArchitectureRules.classesOutsideLayers(List.of(root + ".payment.PaymentFacade",
				root + ".payment.domain.Y", root + ".infrastructure.Z"), root)).containsExactly(root + ".payment.PaymentFacade");
	}

	/** CR-2: pacote aninhado `payment` dentro de outro modulo nao vira o modulo payment. */
	@Test
	void nested_package_named_like_a_module_is_not_that_module() {
		String root = root("ok");
		JavaClasses classes = load("ok");
		assertThatCode(() -> {
			ArchitectureRules.a1(root).check(classes);
			ArchitectureRules.a2(root).check(classes);
			ArchitectureRules.a3(root).check(classes);
			ArchitectureRules.a4(root).check(classes);
			ArchitectureRules.a5(root).check(classes);
			ArchitectureRules.a6(classes, root);
		}).doesNotThrowAnyException();
	}

	/** O pacote de fixtures nunca entra na analise real (DoNotIncludeTests). */
	@Test
	void fixtures_are_excluded_from_main_analysis() {
		JavaClasses real = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
				.importPackages(ArchitectureRulesTest.ROOT_PACKAGE);
		assertThat(real).isNotEmpty();
		assertThat(real.stream().map(c -> c.getName())).noneMatch(n -> n.contains(".fixtures."));
	}
}

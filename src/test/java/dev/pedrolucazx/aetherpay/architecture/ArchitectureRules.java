package dev.pedrolucazx.aetherpay.architecture;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.Stream;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;

/** Regras A1-A6 parametrizadas pelo pacote raiz, para rodarem no codigo real e nos fixtures. */
final class ArchitectureRules {

	static final List<String> BUSINESS_MODULES = List.of("accounting", "payment", "settlement", "fiscal", "simulator");
	static final List<String> MODULES = Stream.concat(BUSINESS_MODULES.stream(), Stream.of("infrastructure")).toList();
	static final List<String> LAYERS = List.of("domain", "service", "repository", "web", "kafka");
	private static final List<String> DOMAIN_MODULES = List.of("accounting", "payment", "settlement", "fiscal");
	private static final String[] FORBIDDEN_DOMAIN_DEPENDENCIES = {
			"org.springframework..", "org.apache.ibatis..", "org.mybatis..", "org.apache.kafka..",
			"com.fasterxml.jackson..", "tools.jackson..", "jakarta.servlet..", "io.lettuce.."
	};

	private ArchitectureRules() {
	}

	static ArchRule a1(String root) {
		return noClasses()
				.that().resideInAPackage(root + ".*.domain..")
				.should().dependOnClassesThat().resideInAnyPackage(FORBIDDEN_DOMAIN_DEPENDENCIES)
				.allowEmptyShould(true)
				.because("A1: domain deve ser Java puro, sem frameworks ou adaptadores");
	}

	static ArchRule a2(String root) {
		return layeredArchitecture()
				.consideringOnlyDependenciesInLayers()
				.layer("web").definedBy(root + ".*.web..")
				.layer("kafka").definedBy(root + ".*.kafka..")
				.layer("service").definedBy(root + ".*.service..")
				.layer("repository").definedBy(root + ".*.repository..")
				.layer("domain").definedBy(root + ".*.domain..")
				.whereLayer("web").mayNotBeAccessedByAnyLayer()
				.whereLayer("kafka").mayNotBeAccessedByAnyLayer()
				.whereLayer("service").mayOnlyBeAccessedByLayers("web", "kafka")
				.whereLayer("repository").mayOnlyBeAccessedByLayers("service")
				.whereLayer("domain").mayOnlyBeAccessedByLayers("web", "kafka", "service", "repository")
				.allowEmptyShould(true)
				.because("A2: web/kafka -> service -> repository -> domain; service/web/kafka -> domain conforme contrato");
	}

	static ArchRule a3(String root) {
		List<ArchRule> rules = new ArrayList<>();
		for (String source : MODULES) {
			for (String target : MODULES) {
				if (source.equals(target)) {
					continue;
				}
				rules.add(noClasses()
						.that().resideInAPackage(root + "." + source + "..")
						.should().dependOnClassesThat().resideInAnyPackage(internalPackagesOf(root, target))
						.allowEmptyShould(true)
						.because("A3: " + source + " nao pode acessar internals de " + target));
			}
		}
		return CompositeArchRule.of(rules).as("A3: isolamento entre modulos");
	}

	static ArchRule a4(String root) {
		return noClasses()
				.that().resideInAnyPackage(packages(root, Stream.concat(DOMAIN_MODULES.stream(), Stream.of("infrastructure")).toList()))
				.should().dependOnClassesThat().resideInAPackage(root + ".simulator..")
				.allowEmptyShould(true)
				.because("A4: modulos de dominio e infrastructure nao podem depender de simulator");
	}

	static ArchRule a5(String root) {
		return noClasses()
				.that().resideInAPackage(root + ".infrastructure..")
				.should().dependOnClassesThat().resideInAnyPackage(packages(root, DOMAIN_MODULES))
				.allowEmptyShould(true)
				.because("A5: infrastructure nao pode importar modulos de dominio");
	}

	/** A6: pacote raiz nao vazio, sem classes fora dos modulos, e modulos de negocio so com camadas conhecidas. */
	static void a6(JavaClasses classes, String root) {
		if (classes.isEmpty()) {
			throw new AssertionError("A6: nenhuma classe analisada em " + root);
		}
		List<String> names = classes.stream().map(JavaClass::getName).toList();
		List<String> outside = classesOutsideModules(names, root);
		if (!outside.isEmpty()) {
			throw new AssertionError("A6: classes fora dos modulos conhecidos: " + String.join(", ", outside));
		}
		List<String> misplaced = classesOutsideLayers(names, root);
		if (!misplaced.isEmpty()) {
			throw new AssertionError("A6: classes de modulo de negocio fora de {domain,service,repository,web,kafka}: "
					+ String.join(", ", misplaced));
		}
	}

	static List<String> classesOutsideModules(Collection<String> classNames, String root) {
		return classNames.stream()
				.filter(name -> !name.equals(root + ".AetherpayApplication"))
				.filter(name -> !MODULES.contains(segment(name, root, 0)))
				.toList();
	}

	static List<String> classesOutsideLayers(Collection<String> classNames, String root) {
		return classNames.stream()
				.filter(name -> BUSINESS_MODULES.contains(segment(name, root, 0)))
				.filter(name -> !LAYERS.contains(segment(name, root, 1)))
				.toList();
	}

	/** Segmento do nome relativo ao pacote raiz; vazio se o nome nao esta sob a raiz. */
	private static String segment(String className, String root, int index) {
		if (!className.startsWith(root + ".")) {
			return "";
		}
		String[] parts = className.substring(root.length() + 1).split("\\.");
		return index < parts.length ? parts[index] : "";
	}

	private static String[] internalPackagesOf(String root, String module) {
		// service e a superficie publica do modulo: nao e interno
		return LAYERS.stream().filter(layer -> !layer.equals("service"))
				.map(layer -> root + "." + module + "." + layer + "..").toArray(String[]::new);
	}

	private static String[] packages(String root, List<String> modules) {
		return modules.stream().map(module -> root + "." + module + "..").toArray(String[]::new);
	}
}

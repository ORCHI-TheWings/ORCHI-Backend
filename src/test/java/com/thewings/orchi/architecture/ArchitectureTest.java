package com.thewings.orchi.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaParameterizedType;
import com.tngtech.archunit.core.domain.JavaType;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * AT-06: package dependencies follow Contracts C1.
 *
 * <p>{@code common} ← {@code security} ← {@code account} ← {@code org} ← {@code score} ← {@code
 * notation} ← {@code practice} (the right side may import the left side). {@code jobs} imports only
 * {@code common} and is imported only by {@code score}, {@code notation}, {@code ops} and {@code
 * infra}. Nobody imports {@code infra} or {@code ops}. Entities of different packages refer to each
 * other by UUID columns, never by JPA associations.
 */
class ArchitectureTest {

  private static final String ROOT = "com.thewings.orchi";
  private static final String COMMON = ROOT + ".common..";
  private static final String SECURITY = ROOT + ".security..";
  private static final String ACCOUNT = ROOT + ".account..";
  private static final String ORG = ROOT + ".org..";
  private static final String SCORE = ROOT + ".score..";
  private static final String NOTATION = ROOT + ".notation..";
  private static final String PRACTICE = ROOT + ".practice..";
  private static final String JOBS = ROOT + ".jobs..";
  private static final String INFRA = ROOT + ".infra..";
  private static final String OPS = ROOT + ".ops..";

  private static final JavaClasses CLASSES =
      new ClassFileImporter()
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
          .importPackages(ROOT);

  @Test
  void packagesDependOnlyInTheContractDirection() {
    layeredArchitecture()
        .consideringOnlyDependenciesInLayers()
        .withOptionalLayers(true)
        .layer("common")
        .definedBy(COMMON)
        .layer("security")
        .definedBy(SECURITY)
        .layer("account")
        .definedBy(ACCOUNT)
        .layer("org")
        .definedBy(ORG)
        .layer("score")
        .definedBy(SCORE)
        .layer("notation")
        .definedBy(NOTATION)
        .layer("practice")
        .definedBy(PRACTICE)
        .layer("jobs")
        .definedBy(JOBS)
        .layer("infra")
        .definedBy(INFRA)
        .layer("ops")
        .definedBy(OPS)
        .whereLayer("security")
        .mayOnlyBeAccessedByLayers(
            "account", "org", "score", "notation", "practice", "infra", "ops")
        .whereLayer("account")
        .mayOnlyBeAccessedByLayers("org", "score", "notation", "practice", "infra", "ops")
        .whereLayer("org")
        .mayOnlyBeAccessedByLayers("score", "notation", "practice", "infra", "ops")
        .whereLayer("score")
        .mayOnlyBeAccessedByLayers("notation", "practice", "infra", "ops")
        .whereLayer("notation")
        .mayOnlyBeAccessedByLayers("practice", "infra", "ops")
        .whereLayer("practice")
        .mayOnlyBeAccessedByLayers("infra", "ops")
        .whereLayer("jobs")
        .mayOnlyBeAccessedByLayers("score", "notation", "ops", "infra")
        .whereLayer("infra")
        .mayNotBeAccessedByAnyLayer()
        .whereLayer("ops")
        .mayNotBeAccessedByAnyLayer()
        .check(CLASSES);
  }

  @Test
  void jobsDependsOnlyOnCommon() {
    noClasses()
        .that()
        .resideInAPackage(JOBS)
        .should()
        .dependOnClassesThat(
            resideInAPackage(ROOT + "..").and(not(resideInAnyPackage(JOBS, COMMON))))
        .check(CLASSES);
  }

  @Test
  void nobodyImportsInfraOrOps() {
    noClasses()
        .that()
        .resideOutsideOfPackages(INFRA, OPS)
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(INFRA, OPS)
        .check(CLASSES);
  }

  @Test
  void entityAssociationsStayInsideTheirPackage() {
    fields()
        .that()
        .areAnnotatedWith(ManyToOne.class)
        .or()
        .areAnnotatedWith(OneToOne.class)
        .or()
        .areAnnotatedWith(OneToMany.class)
        .or()
        .areAnnotatedWith(ManyToMany.class)
        .should(referToEntitiesOfTheirOwnPackage())
        .allowEmptyShould(true)
        .check(CLASSES);
  }

  private static ArchCondition<JavaField> referToEntitiesOfTheirOwnPackage() {
    return new ArchCondition<>("refer only to entities of their own package") {
      @Override
      public void check(JavaField field, ConditionEvents events) {
        String owner = module(field.getOwner());
        for (JavaClass target : referencedClasses(field.getType())) {
          if (!module(target).isEmpty() && !module(target).equals(owner)) {
            String message =
                "%s refers to %s of another package; use a UUID column"
                    .formatted(field.getFullName(), target.getName());
            events.add(SimpleConditionEvent.violated(field, message));
          }
        }
      }
    };
  }

  private static List<JavaClass> referencedClasses(JavaType type) {
    List<JavaClass> classes = new ArrayList<>();
    classes.add(type.toErasure());
    if (type instanceof JavaParameterizedType parameterized) {
      for (JavaType argument : parameterized.getActualTypeArguments()) {
        classes.add(argument.toErasure());
      }
    }
    return classes;
  }

  /** First package segment below {@code com.thewings.orchi}, for example {@code score}. */
  private static String module(JavaClass javaClass) {
    String packageName = javaClass.getPackageName();
    if (!packageName.startsWith(ROOT + ".")) {
      return "";
    }
    String rest = packageName.substring(ROOT.length() + 1);
    int dot = rest.indexOf('.');
    return dot < 0 ? rest : rest.substring(0, dot);
  }
}

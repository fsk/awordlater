package life.awordlater.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.Entity;
import jakarta.persistence.MappedSuperclass;
import life.awordlater.shared.mapper.CentralMapperConfig;
import org.mapstruct.Mapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RestController;

@AnalyzeClasses(packages = "life.awordlater", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

  @ArchTest
  static final ArchRule controllersDoNotDependOnRepositories =
      noClasses()
          .that()
          .resideInAPackage("..controller..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..repository..");

  @ArchTest
  static final ArchRule entitiesDoNotDependOnControllersOrServices =
      noClasses()
          .that()
          .areAnnotatedWith(Entity.class)
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("..controller..", "..service..");

  @ArchTest
  static final ArchRule entitiesDoNotDependOnDtos =
      noClasses()
          .that()
          .areAnnotatedWith(Entity.class)
          .or()
          .areAnnotatedWith(MappedSuperclass.class)
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..dto..");

  @ArchTest
  static final ArchRule mappersDoNotDependOnRepositoriesServicesOrControllers =
      noClasses()
          .that()
          .resideInAPackage("..mapper..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("..repository..", "..service..", "..controller..");

  @ArchTest
  static final ArchRule mapperInterfacesUseCentralConfiguration =
      classes().that().areAnnotatedWith(Mapper.class).should(useCentralMapperConfiguration());

  @ArchTest
  static final ArchRule entityPublicSettersAreForbidden =
      classes()
          .that()
          .resideInAnyPackage("..entity..", "..persistence..")
          .should(notDeclarePublicSetters());

  @ArchTest
  static final ArchRule fieldInjectionIsForbidden =
      noFields().should().beAnnotatedWith(Autowired.class);

  @ArchTest
  static final ArchRule controllersAreNotEntities =
      classes()
          .that()
          .areAnnotatedWith(RestController.class)
          .should()
          .resideInAPackage("..controller..");

  @ArchTest
  static final ArchRule featuresHaveNoCycles =
      slices().matching("life.awordlater.(*)..").should().beFreeOfCycles();

  @ArchTest
  static final ArchRule sharedDoesNotDependOnFeatures =
      noClasses()
          .that()
          .resideInAPackage("life.awordlater.shared..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "life.awordlater.account..",
              "life.awordlater.word..",
              "life.awordlater.plan..",
              "life.awordlater.usage..",
              "life.awordlater.subscription..",
              "life.awordlater.device..",
              "life.awordlater.ai..",
              "life.awordlater.learning..");

  @ArchTest
  static final ArchRule productionMappersAreInterfaces =
      classes().that().areAnnotatedWith(Mapper.class).should().beInterfaces();

  @ArchTest
  static final ArchRule repositoriesDoNotDependOnBusinessExceptions =
      noClasses()
          .that()
          .resideInAPackage("..repository..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..exception..");

  @ArchTest
  static final ArchRule servicesDoNotDependOnPersistenceInfrastructure =
      noClasses()
          .that()
          .resideInAPackage("..service..")
          .should()
          .dependOnClassesThat()
          .haveNameMatching(
              "jakarta\\.persistence\\.EntityManager|org\\.hibernate\\..*|java\\.sql\\..*|javax\\.sql\\..*");

  @ArchTest
  static final ArchRule repositoriesDoNotDependOnControllers =
      noClasses()
          .that()
          .resideInAPackage("..repository..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..controller..");

  @ArchTest
  static final ArchRule mappersDoNotTranslateExceptions =
      noClasses()
          .that()
          .resideInAPackage("..mapper..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..exception..");

  @ArchTest
  static final ArchRule subscriptionHistoryRepositoryDoesNotExposeDeletes =
      noClasses()
          .that()
          .haveSimpleName("SubscriptionTransactionRepository")
          .should()
          .dependOnClassesThat()
          .haveSimpleName("JpaRepository");

  @ArchTest
  static final ArchRule paymentProvidersDoNotDependOnControllers =
      noClasses()
          .that()
          .resideInAPackage("life.awordlater.subscription.provider..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..controller..");

  @ArchTest
  static final ArchRule entitiesDoNotDependOnPaymentProviders =
      noClasses()
          .that()
          .areAnnotatedWith(Entity.class)
          .should()
          .dependOnClassesThat()
          .resideInAPackage("life.awordlater.subscription.provider..");

  @ArchTest
  static final ArchRule unrelatedFeaturesDoNotManufacturePremiumThroughMembershipPolicy =
      noClasses()
          .that()
          .resideInAnyPackage(
              "life.awordlater.word..",
              "life.awordlater.usage..",
              "life.awordlater.account..",
              "life.awordlater.plan..",
              "life.awordlater.device..")
          .should()
          .dependOnClassesThat()
          .haveSimpleName("MembershipPolicy");

  @ArchTest
  static final ArchRule membershipPolicyDoesNotQueryRepositories =
      noClasses()
          .that()
          .haveSimpleName("MembershipPolicy")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..repository..");

  @ArchTest
  static final ArchRule accountEntityDoesNotContainLegacyPremiumState =
      noFields()
          .that()
          .areDeclaredInClassesThat()
          .haveSimpleName("AccountEntity")
          .should()
          .haveName("premium");

  @ArchTest
  static final ArchRule sessionEntityDoesNotContainLegacyPremiumState =
      noFields()
          .that()
          .areDeclaredInClassesThat()
          .haveSimpleName("SessionEntity")
          .should()
          .haveName("premium");

  @ArchTest
  static final ArchRule controllersDoNotDependOnSubscriptionPersistence =
      noClasses()
          .that()
          .resideInAPackage("..controller..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("life.awordlater.subscription.repository..");

  @ArchTest
  static final ArchRule accountPrincipalDoesNotOwnPremiumState =
      noMethods()
          .that()
          .areDeclaredInClassesThat()
          .haveSimpleName("AccountPrincipal")
          .should()
          .haveName("premium");

  @ArchTest
  static final ArchRule featureServicesDoNotQuerySubscriptionTransactionsDirectly =
      noClasses()
          .that()
          .haveSimpleName("VocabularyService")
          .or()
          .haveSimpleName("PlanService")
          .or()
          .haveSimpleName("UsageService")
          .or()
          .haveSimpleName("AccountService")
          .should()
          .dependOnClassesThat()
          .haveSimpleName("SubscriptionTransactionRepository");

  @ArchTest
  static final ArchRule subscriptionEntitiesDoNotExposePremiumGrantDecisions =
      noMethods()
          .that()
          .areDeclaredInClassesThat()
          .haveSimpleName("SubscriptionEntity")
          .should()
          .haveName("grantsPremiumAt");

  @ArchTest
  static final ArchRule subscriptionEntitiesDoNotDependOnEntitlementService =
      noClasses()
          .that()
          .haveSimpleName("SubscriptionEntity")
          .should()
          .dependOnClassesThat()
          .haveSimpleName("EntitlementService");

  @ArchTest
  static final ArchRule controllersDoNotDependOnPaymentProviders =
      noClasses()
          .that()
          .resideInAPackage("..controller..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("life.awordlater.subscription.provider..");

  @ArchTest
  static final ArchRule subscriptionLifecycleDoesNotReadLegacyPremium =
      noClasses()
          .that()
          .haveSimpleName("SubscriptionService")
          .or()
          .haveSimpleName("SubscriptionEventApplicator")
          .or()
          .haveSimpleName("EntitlementService")
          .should()
          .dependOnClassesThat()
          .haveSimpleName("AccountPrincipal");

  @ArchTest
  static final ArchRule controllersDoNotDependOnPersistenceClassification =
      noClasses()
          .that()
          .resideInAPackage("..controller..")
          .should()
          .dependOnClassesThat()
          .haveSimpleNameContaining("PersistenceExceptionClassifier");

  @ArchTest
  static final ArchRule exceptionAdviceStaysCentralized =
      classes()
          .that()
          .areAnnotatedWith(org.springframework.web.bind.annotation.RestControllerAdvice.class)
          .should()
          .resideInAPackage("life.awordlater.shared.exception..");

  @ArchTest
  static final ArchRule servicesDoNotDependOnServletApis =
      noClasses()
          .that()
          .resideInAPackage("..service..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("jakarta.servlet..", "org.springframework.http..");

  @ArchTest
  static final ArchRule aiControllersDoNotAccessFinancialRepositories =
      noClasses()
          .that()
          .resideInAPackage("life.awordlater.ai.controller..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("life.awordlater.subscription.repository..");

  @ArchTest
  static final ArchRule aiProvidersDoNotAccessPersonalVocabularyRepositories =
      noClasses()
          .that()
          .resideInAPackage("life.awordlater.ai.provider..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("life.awordlater.word.repository..");

  @ArchTest
  static final ArchRule aiProvidersDoNotOwnMembershipDecisions =
      noClasses()
          .that()
          .resideInAPackage("life.awordlater.ai.provider..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "life.awordlater.subscription.service..", "life.awordlater.subscription.model..");

  @ArchTest
  static final ArchRule aiControllersDoNotManageQuotaAccounting =
      noClasses()
          .that()
          .resideInAPackage("life.awordlater.ai.controller..")
          .should()
          .dependOnClassesThat()
          .haveSimpleName("AiQuotaRepository");

  @ArchTest
  static final ArchRule generatorAndValidatorStaySeparate =
      noClasses()
          .that()
          .haveSimpleName("MockAiDictionaryGenerator")
          .should()
          .dependOnClassesThat()
          .haveSimpleName("AiDictionaryValidator");

  @ArchTest
  static final ArchRule learningServicesDoNotInvokeAiProviders =
      noClasses()
          .that()
          .resideInAPackage("life.awordlater.learning..")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("life.awordlater.ai.provider..");

  @ArchTest
  static final ArchRule spacedRepetitionPolicyDoesNotAccessRepositories =
      noClasses()
          .that()
          .haveSimpleName("SpacedRepetitionPolicy")
          .or()
          .haveSimpleName("RetentionPolicy")
          .or()
          .haveSimpleName("AdaptiveLearningProfilePolicy")
          .or()
          .haveSimpleName("WeightedCategorySelector")
          .should()
          .dependOnClassesThat()
          .resideInAPackage("..repository..");

  @ArchTest
  static final ArchRule learningPoliciesDoNotDependOnSpringOrControllers =
      noClasses()
          .that()
          .resideInAPackage("life.awordlater.learning.policy..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage("org.springframework..", "..controller..", "..repository..");

  @ArchTest
  static final ArchRule entitlementResolutionDoesNotDependOnLegacyPremiumSources =
      noClasses()
          .that()
          .haveSimpleName("EntitlementService")
          .should()
          .dependOnClassesThat()
          .haveSimpleNameContaining("Account");

  @ArchTest
  static final ArchRule membershipSnapshotsStayIndependentOfPersistenceAndSpring =
      noClasses()
          .that()
          .haveSimpleName("MembershipSnapshot")
          .or()
          .haveSimpleName("MembershipLimits")
          .or()
          .haveSimpleName("Feature")
          .or()
          .haveSimpleName("MembershipTier")
          .or()
          .haveSimpleName("UsageLimit")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "jakarta.persistence..",
              "org.springframework..",
              "..repository..",
              "..entity..",
              "..service..");

  private static ArchCondition<JavaClass> useCentralMapperConfiguration() {
    return new ArchCondition<>("use CentralMapperConfig") {
      @Override
      public void check(JavaClass mapper, ConditionEvents events) {
        Mapper annotation = mapper.getAnnotationOfType(Mapper.class);
        boolean matches = CentralMapperConfig.class.equals(annotation.config());
        events.add(
            new SimpleConditionEvent(
                mapper,
                matches,
                mapper.getName() + " must declare @Mapper(config = CentralMapperConfig.class)"));
      }
    };
  }

  private static ArchCondition<JavaClass> notDeclarePublicSetters() {
    return new ArchCondition<>("not declare public setters") {
      @Override
      public void check(JavaClass entity, ConditionEvents events) {
        entity.getMethods().stream()
            .filter(method -> method.getModifiers().contains(JavaModifier.PUBLIC))
            .filter(method -> method.getName().matches("set[A-Z].*"))
            .forEach(
                method ->
                    events.add(
                        SimpleConditionEvent.violated(
                            entity,
                            entity.getName() + " declares public setter " + method.getName())));
      }
    };
  }
}

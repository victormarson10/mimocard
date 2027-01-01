package com.mimocard.principal;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/** Garante que as dependências apontam para dentro: adaptador -> aplicacao -> dominio. */
class ArquiteturaTest {

    private static final String DOMINIO = "com.mimocard.principal.dominio..";
    private static final String APLICACAO = "com.mimocard.principal.aplicacao..";
    private static final String ADAPTADOR = "com.mimocard.principal.adaptador..";
    private static final String CONFIG = "com.mimocard.principal.config..";

    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages("com.mimocard.principal");

    // allowEmptyShould(true): as camadas ainda estão vazias.
    // Retirar de cada regra quando a camada ganhar a primeira classe.

    @Test
    void dominioUsaSomenteJava() {
        classes().that().resideInAPackage(DOMINIO)
                .should().onlyDependOnClassesThat().resideInAnyPackage(DOMINIO, "java..")
                .allowEmptyShould(true)
                .check(CLASSES);
    }

    @Test
    void aplicacaoConheceSomenteODominio() {
        classes().that().resideInAPackage(APLICACAO)
                .should().onlyDependOnClassesThat().resideInAnyPackage(APLICACAO, DOMINIO, "java..")
                .allowEmptyShould(true)
                .check(CLASSES);
    }

    @Test
    void adaptadorNaoConheceConfig() {
        noClasses().that().resideInAPackage(ADAPTADOR)
                .should().dependOnClassesThat().resideInAPackage(CONFIG)
                .allowEmptyShould(true)
                .check(CLASSES);
    }
}

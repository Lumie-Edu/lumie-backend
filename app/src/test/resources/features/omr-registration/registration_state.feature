@BDD @ATDD
Feature: Confirm immutable library OMR forms

  @ATDD-US3-021
  Scenario Outline: Reject operations from a stale editor
    Given a library registration has an analyzed draft and a current version
    When an editor with an older version tries to "<operation>"
    Then the registration is still unconfirmed

    Examples:
      | operation     |
      | confirm       |

  @ATDD-US5-001
  Scenario: A confirmed library form remains immutable when referenced by an exam
    Given an academy library form has a confirmed source
    When the form is used for a new exam and an attempt is made to change it
    Then the exam still has its original confirmed layout and source

  @ATDD-US2-020
  Scenario Outline: Reject independently invalid marking coordinates and identities
    Given a library registration has an analyzed draft and a current version
    When the draft is saved with "<invalid marking>"
    Then the registration is still unconfirmed

    Examples:
      | invalid marking              |
      | negative coordinate          |
      | beyond source dimensions     |
      | non-finite coordinate        |
      | duplicate semantic identity  |
      | duplicate spatial position   |

  @ATDD-US2-019
  Scenario Outline: An ambiguous or incomplete identification area must be resolved
    Given a library registration has an analyzed draft and a current version
    When the editor confirms with "<phone area>"
    Then the registration is still unconfirmed

    Examples:
      | phone area                      |
      | no choice among nine columns    |
      | a selected column without 0–9   |

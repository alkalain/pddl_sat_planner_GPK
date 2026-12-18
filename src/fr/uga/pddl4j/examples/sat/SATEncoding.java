package fr.uga.pddl4j.examples.sat;

import fr.uga.pddl4j.plan.Plan;
import fr.uga.pddl4j.plan.SequentialPlan;
import fr.uga.pddl4j.problem.Problem;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.sat4j.core.Vec;
import org.sat4j.core.VecInt;
import org.sat4j.specs.IVecInt;
import fr.uga.pddl4j.problem.operator.Action;

/**
 * Encoding of a planning problem into a SAT formula (CNF), and decoding of a
 * model of this formula into a plan.
 *
 * <p>
 * The formula for a plan of maximum size n must be satisfiable if and only if
 * there is a plan of at most n steps. Each fluent at each time step and each
 * action at each time step must be represented by a SAT variable.
 * </p>
 *
 * <p>
 * SAT4J reminders:
 * </p>
 * <ul>
 * <li>a variable is a strictly positive integer (1, 2, 3, ...): 0 is not a
 * valid variable;</li>
 * <li>a literal is a variable x (x is true) or its opposite -x (x is false);</li>
 * <li>a clause is an IVecInt: new VecInt(new int[] {x, -y, z}) means
 * (x OR NOT y OR z);</li>
 * <li>add a clause to the formula with: clauses.push(new VecInt(new int[] {...}));</li>
 * <li>a model returned by the solver is an int[] containing, for each variable
 * v, v if v is true and -v if v is false.</li>
 * </ul>
 *
 * <p>
 * See {@link Helpers} to know how to access the fluents, the actions, the
 * initial state and the goal of the problem.
 * </p>
 *
 * <p>
 * TODO (students): complete all the methods of this class.
 * </p>
 */
public class SATEncoding {

    /**
     * The problem to encode.
     */
    private final Problem problem;

    /**
     * Creates the encoding of a problem.
     *
     * @param problem the problem to encode.
     */
    public SATEncoding(Problem problem) {
        this.problem = problem;
    }

    // ==================================================================================
    // VARIABLES OF THE FORMULA
    // ==================================================================================

    /**
     * Returns the number of variables of the formula for a plan of maximum size
     * sizePlan (used to initialize the SAT solver).
     *
     * @param sizePlan the maximum size of the plan.
     * @return the number of variables.
     */
    public int getNumberOfVariables(int sizePlan) {
        int nbFluents = problem.getFluents().size();
        int nbActions = problem.getActions().size();
        return (sizePlan + 1) * nbFluents + sizePlan * nbActions;
    }

    // ==================================================================================
    // ENCODING
    // ==================================================================================

    /**
     * Encodes the initial state.
     *
     * @param clauses the formula to which the clauses are added.
     */
    private void encodeInitialState(Vec<IVecInt> clauses) {
        // Les fluents vrais dans l'état initial
        for (int fluent : Helpers.getFluentIndices(problem.getInitialState().getPositiveFluents())) {
            clauses.push(new VecInt(new int[]{
                fluentVariable(fluent, 0)
            }));
        }

        // Les fluents faux dans l'état initial
        for (int fluent : Helpers.getFluentIndices(Helpers.getNegativeFluentsOfInitialState(problem))) {
            clauses.push(new VecInt(new int[]{
                -fluentVariable(fluent, 0)
            }));
        }
    }

    /**
     * Encodes the goal.
     *
     * @param sizePlan the maximum size of the plan.
     * @param clauses  the formula to which the clauses are added.
     */
    private void encodeGoal(int sizePlan, Vec<IVecInt> clauses) {
          // Les fluents positifs du but doivent être vrais à la fin du plan
        for (int fluent : Helpers.getFluentIndices(problem.getGoal().getPositiveFluents())) {
            clauses.push(new VecInt(new int[]{
                fluentVariable(fluent, sizePlan)
            }));
        }

        // Les fluents négatifs du but doivent être faux à la fin du plan
        for (int fluent : Helpers.getFluentIndices(problem.getGoal().getNegativeFluents())) {
            clauses.push(new VecInt(new int[]{
                -fluentVariable(fluent, sizePlan)
            }));
        }
    }

    /**
     * Encodes the actions: their preconditions and their effects.
     *
     * @param sizePlan the maximum size of the plan.
     * @param clauses  the formula to which the clauses are added.
     */
    private void encodeActions(int sizePlan, Vec<IVecInt> clauses) {
        for (int currentStep = 0; currentStep < sizePlan; currentStep++) {
            for (int a = 0; a < problem.getActions().size(); a++) {
                Action action = problem.getActions().get(a);
                int actionVar = actionVariable(a, currentStep, sizePlan);
                // Récupère les préconditions positives
                for (int fluent : Helpers.getFluentIndices(action.getPrecondition().getPositiveFluents())) {
                    clauses.push(new VecInt(new int[]{
                        -actionVar,
                        fluentVariable(fluent, currentStep)
                    }));
                }

                // Récupère les préconditions négatives
                for (int fluent : Helpers.getFluentIndices(action.getPrecondition().getNegativeFluents())) {
                    clauses.push(new VecInt(new int[]{
                        -actionVar,
                        -fluentVariable(fluent, currentStep)
                    }));
                }

                // Applique effets positifs
                for (int i : Helpers.getFluentIndices(action.getUnconditionalEffect().getPositiveFluents())) {
                    clauses.push(new VecInt(new int[]{
                        -actionVar,
                        fluentVariable(i, currentStep + 1)
                    }));
                }

                // Applique effets négatifs
                for (int i : Helpers.getFluentIndices(
                        action.getUnconditionalEffect().getNegativeFluents())) {
                    clauses.push(new VecInt(new int[]{
                        -actionVar,
                        -fluentVariable(i, currentStep + 1)
                    }));
                }
            }
        }
    }

    /**
     * Encodes the explanatory frame axioms: if a fluent changes its value between
     * two consecutive time steps, an action that can cause this change was
     * executed.
     *
     * @param sizePlan the maximum size of the plan.
     * @param clauses  the formula to which the clauses are added.
     */
    private void encodeFrameAxioms(int sizePlan, Vec<IVecInt> clauses) {
        int nbFluents = problem.getFluents().size();

    for (int currentStep = 0; currentStep < sizePlan; currentStep++) {

        for (int f = 0; f < nbFluents; f++) {

            // Cas où le fluent devient vrai
            VecInt positiveClause = new VecInt();

            positiveClause.push(fluentVariable(f, currentStep));
            positiveClause.push(-fluentVariable(f, currentStep + 1));

            // Chercher les actions qui ajoutent ce fluent
            for (int a = 0; a < problem.getActions().size(); a++) {
                Action action = problem.getActions().get(a);
                List<Integer> effects = Helpers.getFluentIndices(
                    action.getUnconditionalEffect().getPositiveFluents()
                );
                if (effects.contains(f)) {
                    positiveClause.push(actionVariable(a, currentStep, sizePlan));
                }
            }

            clauses.push(positiveClause);

            // Cas où le fluent devient faux
            VecInt negativeClause = new VecInt();
            negativeClause.push(-fluentVariable(f, currentStep));
            negativeClause.push(fluentVariable(f, currentStep + 1));

            // Chercher les actions qui suppriment ce fluent
            for (int a = 0; a < problem.getActions().size(); a++) {
                Action action = problem.getActions().get(a);
                List<Integer> effects = Helpers.getFluentIndices(
                    action.getUnconditionalEffect().getNegativeFluents()
                );

                if (effects.contains(f)) {
                    negativeClause.push(actionVariable(a, currentStep, sizePlan));
                }
            }
            clauses.push(negativeClause);
        }
    }   
    }

    /**
     * Encodes the mutual exclusion of the actions: at most one action is executed
     * at each time step.
     *
     * @param sizePlan the maximum size of the plan.
     * @param clauses  the formula to which the clauses are added.
     */
    private void encodeActionMutex(int sizePlan, Vec<IVecInt> clauses) {
        List<Action> actions = problem.getActions();
        for (int currentStep = 0; currentStep < sizePlan; currentStep++) {
            // Au moins une action doit être exécutée à l'instant t
            VecInt atLeastOne = new VecInt();
            for (int currentAction = 0; currentAction < actions.size(); currentAction++) {
                atLeastOne.push(actionVariable(currentAction, currentStep, sizePlan));
            }

            clauses.push(atLeastOne);
            // Au plus une action doit être exécutée à l'instant t
            for (int a1 = 0; a1 < actions.size(); a1++) {
                for (int a2 = a1 + 1; a2 < actions.size(); a2++) {
                    clauses.push(new VecInt(new int[]{
                        -actionVariable(a1, currentStep, sizePlan),
                        -actionVariable(a2, currentStep, sizePlan)
                    }));
                }
            }
        }
    }

    /**
     * Encodes the problem into a CNF formula that is satisfiable if and only if
     * there is a plan of at most sizePlan steps.
     *
     * @param sizePlan the maximum size of the plan.
     * @return the clauses of the formula.
     */
    public Vec<IVecInt> encode(int sizePlan) {
        Vec<IVecInt> clauses = new Vec<>();
        encodeInitialState(clauses);
        encodeGoal(sizePlan, clauses);
        encodeActions(sizePlan, clauses);
        encodeFrameAxioms(sizePlan, clauses);
        encodeActionMutex(sizePlan, clauses);
        return clauses;
    }

    // ==================================================================================
    // DECODING
    // ==================================================================================

    /**
     * Builds the plan from a model of the formula.
      * Use plan.add(plan.size(), action) to add an action at the end of the plan
     * (the actions must be added in the order of the time steps).
     *
     * @param model    the model returned by the SAT solver.
     * @param sizePlan the maximum size of the plan.
     * @return the plan.
     */
    public Plan decode(int[] model, int sizePlan) {
        Plan plan = new SequentialPlan();
        int nbActions = problem.getActions().size();

        // Récupérer les variables SAT vraies
        Set<Integer> trueVariables = new HashSet<>();
        for (int variable : model) {
            if (variable > 0) {
                trueVariables.add(variable);
            }
        }

        // Parcourir chaque instant du plan
        for (int instant = 0; instant < sizePlan; instant++) {
            // Parcourir toutes les actions
            for (int currentAction = 0; currentAction < nbActions; currentAction++) {
                int variable = actionVariable(currentAction, instant, sizePlan);
                if (trueVariables.contains(variable)) {
                    plan.add(instant, problem.getActions().get(currentAction));
                }
            }
        }
        return plan;
    }

    /**
     * Returns the SAT variable associated with a fluent at a given time step.
     */
    private int fluentVariable(int fluentIndex, int time) {
        int nbFluents = problem.getFluents().size();
        int result = time * nbFluents + fluentIndex + 1;
        return result;
    }

    /**
     * Returns the SAT variable associated with an action at a given time step.
     */
    private int actionVariable(int action, int time, int sizePlan) {
        int nbFluents = problem.getFluents().size();
        int nbActions = problem.getActions().size();
        int result = (sizePlan + 1) * nbFluents
            + time * nbActions
            + action + 1;
        return result;
    }
}

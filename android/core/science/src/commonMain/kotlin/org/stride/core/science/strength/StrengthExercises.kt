package org.stride.core.science.strength

/*
 * The exercise texts of the strength library. Mirrors packages/core/src/coach/strength-library.ts (ROWS), word for
 * word; the golden strength.json pins them.
 */

/** Every exercise in the library, in a fixed order. */
val STRENGTH_EXERCISES: List<StrengthExercise> = listOf(
    StrengthExercise(
        id = "squat",
        name = "Squat",
        cue = "Sit back and down, whole foot on the floor, then stand tall.",
        perSide = false,
        easier = StrengthOption("Squat to a chair", "Touch the chair lightly, then stand up."),
        harder = StrengthOption("Slow squat", "Take three seconds down, pause, then stand.")
    ),
    StrengthExercise(
        id = "split-squat",
        name = "Split squat",
        cue = "One foot forward, drop the back knee straight down, push up through the front foot.",
        perSide = true,
        easier = StrengthOption("Supported split squat", "Hold a wall or chair and go only as low as is comfortable."),
        harder = StrengthOption("Rear-foot raised split squat", "Rest the back foot on a low step.")
    ),
    StrengthExercise(
        id = "reverse-lunge",
        name = "Reverse lunge",
        cue = "Step back, lower with control, and push through the front foot to stand.",
        perSide = true,
        easier = StrengthOption("Short reverse lunge", "Take a smaller step and hold a wall."),
        harder = StrengthOption("Reverse lunge to knee drive", "Finish each rep standing tall on one leg.")
    ),
    StrengthExercise(
        id = "single-leg-bridge",
        name = "Single-leg glute bridge",
        cue = "On your back, one foot down, lift the hips level and lower slowly.",
        perSide = true,
        easier = StrengthOption("Glute bridge", "Keep both feet down and lift the hips."),
        harder = StrengthOption("Raised single-leg bridge", "Put the working foot on a low step.")
    ),
    StrengthExercise(
        id = "single-leg-hinge",
        name = "Single-leg hinge",
        cue = "Stand on one leg with a soft knee, tip forward from the hip with a flat back, then stand.",
        perSide = true,
        easier = StrengthOption("Hinge with toe support", "Keep the back toes lightly on the floor."),
        harder = StrengthOption("Slow single-leg hinge", "Take three seconds down and do not touch the floor.")
    ),
    StrengthExercise(
        id = "side-leg-raise",
        name = "Side-lying leg raise",
        cue = "Lie on your side, lift the straight top leg a little behind you, lower slowly.",
        perSide = true,
        easier = StrengthOption("Bent-knee side raise", "Bend both knees and lift the top knee."),
        harder = StrengthOption("Slow side raise", "Pause for two seconds at the top.")
    ),
    StrengthExercise(
        id = "calf-raise",
        name = "Single-leg calf raise",
        cue = "Rise as high as you can on one foot, then lower slowly.",
        perSide = true,
        easier = StrengthOption("Two-leg calf raise", "Use both feet and a wall for balance."),
        harder = StrengthOption("Calf raise off a step", "Let the heel drop below the step each time.")
    ),
    StrengthExercise(
        id = "bent-knee-calf-raise",
        name = "Bent-knee calf raise",
        cue = "Keep the knee softly bent while you rise and lower on one foot.",
        perSide = true,
        easier = StrengthOption("Two-leg bent-knee raise", "Use both feet and a wall for balance."),
        harder = StrengthOption("Bent-knee raise off a step", "Let the heel drop below the step each time.")
    ),
    StrengthExercise(
        id = "side-plank",
        name = "Side plank",
        cue = "On your forearm, make one straight line from head to feet.",
        perSide = true,
        easier = StrengthOption("Side plank on knees", "Bend the knees and keep the hips forward."),
        harder = StrengthOption("Side plank with top leg lifted", "Hold the top leg just above the other.")
    ),
    StrengthExercise(
        id = "plank",
        name = "Front plank",
        cue = "On your forearms, squeeze the glutes and keep the back flat.",
        perSide = false,
        easier = StrengthOption("Plank on knees", "Same straight line, from head to knees."),
        harder = StrengthOption("Plank with leg lift", "Lift one foot at a time without moving the hips.")
    ),
    StrengthExercise(
        id = "dead-bug",
        name = "Dead bug",
        cue = "On your back, press the lower back down and reach one arm and the opposite leg away.",
        perSide = true,
        easier = StrengthOption("Heel taps", "Keep the arms still and lower one heel at a time."),
        harder = StrengthOption("Slow dead bug", "Take four seconds to reach out.")
    ),
    StrengthExercise(
        id = "bird-dog",
        name = "Bird dog",
        cue = "On hands and knees, reach one arm and the opposite leg long without tipping.",
        perSide = true,
        easier = StrengthOption("Leg reach only", "Keep both hands down."),
        harder = StrengthOption("Bird dog with pause", "Hold the reach for three seconds.")
    ),
    StrengthExercise(
        id = "push-up",
        name = "Push-up",
        cue = "Hands under the shoulders, body in one line, chest towards the floor.",
        perSide = false,
        easier = StrengthOption("Push-up on a table", "Put your hands on a table or wall."),
        harder = StrengthOption("Slow push-up", "Take three seconds down.")
    ),
    StrengthExercise(
        id = "goblet-squat",
        name = "Goblet squat",
        cue = "Hold one dumbbell at the chest, sit down between the knees, stand tall.",
        perSide = false,
        easier = StrengthOption("Goblet squat to a chair", "Use a lighter weight and touch the chair."),
        harder = StrengthOption("Goblet squat with pause", "Pause for two seconds at the bottom.")
    ),
    StrengthExercise(
        id = "dumbbell-deadlift",
        name = "Dumbbell Romanian deadlift",
        cue = "Soft knees, push the hips back, slide the weights down the thighs, stand up.",
        perSide = false,
        easier = StrengthOption("Lighter, shorter deadlift", "Stop at the knees."),
        harder = StrengthOption("Staggered-stance deadlift", "Put most of your weight on the front foot; swap feet halfway.")
    ),
    StrengthExercise(
        id = "dumbbell-split-squat",
        name = "Dumbbell split squat",
        cue = "Weights at your sides, drop the back knee straight down, push up through the front foot.",
        perSide = true,
        easier = StrengthOption("Split squat without weight", "Hold a wall for balance."),
        harder = StrengthOption("Rear-foot raised split squat", "Rest the back foot on a low step.")
    ),
    StrengthExercise(
        id = "dumbbell-single-leg-deadlift",
        name = "Single-leg deadlift",
        cue = "Stand on one leg, tip forward from the hip with a flat back, then stand.",
        perSide = true,
        easier = StrengthOption("Deadlift with toe support", "Keep the back toes lightly on the floor."),
        harder = StrengthOption("Slow single-leg deadlift", "Take three seconds down.")
    ),
    StrengthExercise(
        id = "dumbbell-step-up",
        name = "Dumbbell step-up",
        cue = "Whole foot on a step, stand up without pushing off the floor, lower slowly.",
        perSide = true,
        easier = StrengthOption("Step-up without weight", "Use a lower step."),
        harder = StrengthOption("Higher step-up", "Use a step at about knee height.")
    ),
    StrengthExercise(
        id = "weighted-calf-raise",
        name = "Calf raise with a weight",
        cue = "Hold a weight, rise high on one foot, lower slowly.",
        perSide = true,
        easier = StrengthOption("Two-leg calf raise with a weight", "Use both feet."),
        harder = StrengthOption("Weighted calf raise off a step", "Let the heel drop below the step each time.")
    ),
    StrengthExercise(
        id = "row",
        name = "One-arm row",
        cue = "Flat back, pull the band or dumbbell to your ribs, lower slowly.",
        perSide = true,
        easier = StrengthOption("Lighter row", "Use a lighter band or weight and support your free hand."),
        harder = StrengthOption("Row with pause", "Pause for two seconds at the top.")
    ),
    StrengthExercise(
        id = "band-side-step",
        name = "Side steps with a band",
        cue = "Band above the knees, small steps to the side, toes forward.",
        perSide = true,
        easier = StrengthOption("Side steps without a band", "Stay in a small squat."),
        harder = StrengthOption("Side steps, band at the ankles", "Keep the feet hip-width apart.")
    ),
    StrengthExercise(
        id = "overhead-press",
        name = "Standing press",
        cue = "Ribs down, press the weights overhead, lower slowly.",
        perSide = false,
        easier = StrengthOption("Seated press", "Sit on a chair and use lighter weights."),
        harder = StrengthOption("Half-kneeling press", "Kneel on one knee; swap knees halfway.")
    ),
    StrengthExercise(
        id = "barbell-squat",
        name = "Barbell squat",
        cue = "Brace, sit down between the hips, drive up through the whole foot.",
        perSide = false,
        easier = StrengthOption("Leg press", "Use a comfortable depth and keep your back on the pad."),
        harder = StrengthOption("Barbell squat with pause", "Pause for two seconds at the bottom with less weight.")
    ),
    StrengthExercise(
        id = "romanian-deadlift",
        name = "Romanian deadlift",
        cue = "Bar close, soft knees, push the hips back, stand up tall.",
        perSide = false,
        easier = StrengthOption("Dumbbell Romanian deadlift", "Use dumbbells and stop at the knees."),
        harder = StrengthOption("Staggered-stance deadlift", "Put most of your weight on the front foot; swap feet halfway.")
    ),
    StrengthExercise(
        id = "deadlift",
        name = "Deadlift",
        cue = "Flat back, bar or trap bar close, push the floor away.",
        perSide = false,
        easier = StrengthOption("Deadlift from blocks", "Raise the bar so you start higher."),
        harder = StrengthOption("Deadlift with pause", "Pause just off the floor with less weight.")
    ),
    StrengthExercise(
        id = "machine-calf-raise",
        name = "Standing calf raise machine",
        cue = "Full stretch at the bottom, rise high, lower slowly.",
        perSide = false,
        easier = StrengthOption("Two-leg calf raise off a step", "Use body weight only."),
        harder = StrengthOption("Single-leg machine calf raise", "Use less weight; swap legs halfway.")
    ),
    StrengthExercise(
        id = "seated-calf-raise",
        name = "Seated calf raise",
        cue = "Knees bent, press up through the balls of the feet, lower slowly.",
        perSide = false,
        easier = StrengthOption("Lighter seated calf raise", "Use less weight and a full range."),
        harder = StrengthOption("Seated calf raise with pause", "Pause for two seconds at the top.")
    ),
    StrengthExercise(
        id = "seated-row",
        name = "Seated row",
        cue = "Sit tall, pull to the ribs, let the weight back slowly.",
        perSide = false,
        easier = StrengthOption("Lighter seated row", "Use less weight and keep the back still."),
        harder = StrengthOption("Seated row with pause", "Pause for two seconds at the ribs.")
    ),
    StrengthExercise(
        id = "pulldown",
        name = "Lat pulldown",
        cue = "Pull the bar to the top of the chest, elbows down, lower slowly.",
        perSide = false,
        easier = StrengthOption("Lighter pulldown", "Use less weight and a full range."),
        harder = StrengthOption("Pull-up", "Use a band or the assisted machine if you need it.")
    ),
    StrengthExercise(
        id = "hip-thrust",
        name = "Hip thrust",
        cue = "Upper back on a bench, drive the hips up until level, lower slowly.",
        perSide = false,
        easier = StrengthOption("Glute bridge with a weight", "Do it from the floor."),
        harder = StrengthOption("Hip thrust with pause", "Pause for two seconds at the top.")
    ),
    StrengthExercise(
        id = "pallof-press",
        name = "Pallof press",
        cue = "Stand side-on to the cable, press it away from your chest, and do not let it turn you.",
        perSide = true,
        easier = StrengthOption("Kneeling Pallof press", "Use less weight and kneel on both knees."),
        harder = StrengthOption("Pallof press with pause", "Hold your arms out for three seconds.")
    ),
    StrengthExercise(
        id = "ankle-hops",
        name = "Ankle hops",
        cue = "Small, quick two-foot hops with stiff ankles and soft knees.",
        perSide = false,
        easier = StrengthOption("Fast calf raises", "Keep the toes on the floor."),
        harder = StrengthOption("Single-leg ankle hops", "Swap legs halfway.")
    ),
    StrengthExercise(
        id = "march",
        name = "March on the spot",
        cue = "Tall posture, lift the knees and swing the arms.",
        perSide = false,
        easier = StrengthOption("Easy walk", "Walk around for the same time."),
        harder = StrengthOption("Easy skip on the spot", "Stay light on your feet.")
    ),
    StrengthExercise(
        id = "easy-squats",
        name = "Easy squats",
        cue = "Smooth half squats, a little deeper each time.",
        perSide = false,
        easier = StrengthOption("Squats to a chair", "Touch the chair and stand."),
        harder = StrengthOption("Squat and reach", "Reach overhead as you stand.")
    ),
    StrengthExercise(
        id = "leg-swings",
        name = "Leg swings",
        cue = "Hold a wall and swing one leg forward and back, relaxed.",
        perSide = true,
        easier = StrengthOption("Small leg swings", "Keep the swing low."),
        harder = StrengthOption("Leg swings without support", "Balance without the wall.")
    ),
    StrengthExercise(
        id = "side-leg-swings",
        name = "Side leg swings",
        cue = "Face a wall and swing one leg across the body and out.",
        perSide = true,
        easier = StrengthOption("Small side swings", "Keep the swing low."),
        harder = StrengthOption("Side swings on the toes", "Rise slightly on the standing foot.")
    ),
    StrengthExercise(
        id = "walking-lunge",
        name = "Walking lunges",
        cue = "Long, easy steps, back knee towards the floor.",
        perSide = false,
        easier = StrengthOption("Standing lunges", "Step back and return, holding a wall."),
        harder = StrengthOption("Walking lunge with a turn", "Turn towards the front leg each step.")
    ),
    StrengthExercise(
        id = "skips",
        name = "Skips",
        cue = "Light, rhythmic skips with a quick knee lift.",
        perSide = false,
        easier = StrengthOption("High march", "Lift the knees without leaving the floor."),
        harder = StrengthOption("Fast skips", "Make each step quicker, not higher.")
    ),
    StrengthExercise(
        id = "butt-kicks",
        name = "Heel flicks",
        cue = "Jog on the spot and flick the heels up, quick and light.",
        perSide = false,
        easier = StrengthOption("Standing heel flicks", "Lift one heel at a time."),
        harder = StrengthOption("Fast heel flicks", "Speed up for the last ten seconds.")
    ),
    StrengthExercise(
        id = "ankle-rocks",
        name = "Ankle rocks",
        cue = "Foot flat near a wall, move the knee towards the wall and back.",
        perSide = true,
        easier = StrengthOption("Seated ankle rocks", "Sit and slide the foot back under the knee."),
        harder = StrengthOption("Ankle rocks, foot further back", "Move the foot back while the heel stays down.")
    ),
    StrengthExercise(
        id = "hip-flexor-stretch",
        name = "Kneeling hip stretch",
        cue = "Kneel on one knee, squeeze that glute, and shift gently forward.",
        perSide = true,
        easier = StrengthOption("Standing hip stretch", "Take a long step and bend the front knee."),
        harder = StrengthOption("Hip stretch with reach", "Reach the same-side arm overhead.")
    ),
    StrengthExercise(
        id = "hip-switches",
        name = "Hip switches",
        cue = "Sit with the knees bent and wide, and let both knees fall from side to side.",
        perSide = false,
        easier = StrengthOption("Hip switches, hands behind", "Lean back on your hands."),
        harder = StrengthOption("Hip switches without hands", "Sit tall with the arms in front.")
    ),
    StrengthExercise(
        id = "hamstring-floss",
        name = "Hamstring bend and straighten",
        cue = "On your back, hold behind one thigh, and slowly straighten and bend the knee.",
        perSide = true,
        easier = StrengthOption("Seated knee straightening", "Do it from a chair."),
        harder = StrengthOption("Standing toe-up reach", "Heel forward on the floor, hinge gently towards it.")
    ),
    StrengthExercise(
        id = "calf-stretch",
        name = "Calf stretch",
        cue = "Hands on a wall, back leg straight, heel down.",
        perSide = true,
        easier = StrengthOption("Seated towel stretch", "Loop a towel round the foot and pull gently."),
        harder = StrengthOption("Calf stretch off a step", "Let one heel hang below the step.")
    ),
    StrengthExercise(
        id = "cat-cow",
        name = "Cat and cow",
        cue = "On hands and knees, slowly round the back, then let it dip.",
        perSide = false,
        easier = StrengthOption("Seated cat and cow", "Do it sitting on a chair."),
        harder = StrengthOption("Slow cat and cow", "Breathe out fully in each position.")
    ),
    StrengthExercise(
        id = "open-book",
        name = "Open book",
        cue = "Lie on your side, knees bent, and open the top arm across your body.",
        perSide = true,
        easier = StrengthOption("Small open book", "Put a cushion under the arm."),
        harder = StrengthOption("Open book, top leg straight", "Straighten the top leg on the floor.")
    ),
    StrengthExercise(
        id = "lunge-twist",
        name = "Lunge with a turn",
        cue = "Long lunge, both hands down, then turn and reach one arm to the ceiling.",
        perSide = true,
        easier = StrengthOption("Lunge with a turn, knee down", "Rest the back knee on the floor."),
        harder = StrengthOption("Lunge with a turn and hold", "Hold the reach for two breaths.")
    ),
    StrengthExercise(
        id = "child-pose",
        name = "Child’s pose",
        cue = "Sit back on your heels, reach the arms forward, breathe slowly.",
        perSide = false,
        easier = StrengthOption("Child’s pose with a cushion", "Put a cushion between hips and heels."),
        harder = StrengthOption("Child’s pose to the side", "Walk the hands to each side in turn.")
    )
)

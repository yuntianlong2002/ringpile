package md.thomas.openoura.data

/**
 * How each number in the app is worked out, for the one who looks at it. Written from the core
 * (`crates/oura-summary`), and HowTest holds the figures named here to the ones used there.
 */
enum class How(
    val title: String,
    val made: Made,
    /** What it is, in a sentence or two. */
    val what: String,
    val steps: List<String>,
    /** What it cannot tell. */
    val limits: List<String>,
    val sources: List<String> = emptyList(),
) {
    ENERGY(
        "Energy", Made.OWN,
        "What is left of your day, from 0 to 100. It starts at the morning's readiness and falls as the day is used.",
        listOf(
            "The day is followed a quarter of an hour at a time, from the moment you woke to the newest reading from the ring.",
            "Being awake costs half a point a quarter, so 32 points in a day of 16 hours.",
            "Moving costs by how hard and how long. A day that is usual for you costs 25 points in all, and a day twice as active costs twice that. Usual is the middle of your last 30 days.",
            "Sitting still with a pulse clearly above your own quiet pulse costs up to 1.5 points a quarter. Clearly below it gives up to 1 point back.",
            "A nap gives 2 points a quarter. It never goes under 5.",
            "Your own usual takes at least 7 days of wear. Until then movement is measured against a common day, and the pulse is not judged.",
        ),
        listOf(
            "The shape is common to scores of this kind. The amounts are Ringpile's own judgement, not something research has settled.",
            "A raised pulse can be stress, but also coffee, heat, a meal or an illness. The ring cannot tell them apart.",
            "Where the ring sent nothing, only being awake is counted, and the page says for how long.",
        ),
    ),
    READINESS(
        "Readiness", Made.OWN,
        "How ready your body looks in the morning, from 0 to 100. It is set once, when you wake, and 85 is an ordinary morning.",
        listOf(
            "Six things go into it: HRV 30%, lowest pulse 20%, sleep last night 20%, sleep debt 15%, skin temperature 10% and yesterday's activity 5%.",
            "HRV, pulse, temperature and activity are compared with the middle of your own last 30 nights, and with how much they usually swing.",
            "Higher HRV and a lower pulse than usual pull it up. A temperature away from usual pulls it down, whichever way it goes.",
            "Sleep is measured against what you need, which is also explained here, under sleep debt.",
            "Something that is missing is left out and does not count as bad.",
            "85 and up is Ready, 70 and up is Fine, 55 and up is Go a little easy, and under that is Take it easy.",
        ),
        listOf(
            "Research agrees on the directions. The weights are Ringpile's own judgement.",
            "It needs at least 7 nights, or there is nothing to compare with.",
            "It is not Oura's readiness score and will not match it. It is not medical advice.",
        ),
    ),
    PULSE(
        "Pulse", Made.MEASURED,
        "How many times your heart beats in a minute.",
        listOf(
            "The ring measures it with light through the skin: now and then through the day, and closely at night. The charts show what it sent, and a gap is a time when it sent nothing.",
            "The resting pulse is the lowest of the night's averages. The ring makes one about every five minutes.",
            "Measure my pulse now asks the ring for every single heartbeat for one minute.",
            "Far out on a chart, neighbouring measurements are drawn as their average. Zoom in to see each one.",
        ),
        listOf(
            "Movement, cold fingers and a loose ring all make it less sure.",
            "During hard exercise a ring is less exact than a strap around the chest.",
        ),
    ),
    HRV(
        "HRV", Made.MEASURED,
        "How much the time between your heartbeats varies, in milliseconds. It usually falls with strain, alcohol, short sleep and illness, and rises with rest.",
        listOf(
            "The measure is RMSSD: how far each gap between two beats is from the one before it, squared, averaged, and the root of that.",
            "At night the ring works out an average about every five minutes. The night's number is the average of them all.",
            "Your usual is a running average of the nights before, which moves slowly so that one odd night does not shift it.",
            "In a breathing exercise the app works it out itself, from the single beats. A beat far from its neighbours is left out. If fewer than 7 in 10 are good, no HRV is shown.",
        ),
        listOf(
            "It is personal: 30 can be as good for one as 90 for another. Compare it only with yourself.",
            "One night says little. The average of a week says more.",
            "It rises and falls with the stages of sleep, so its slope through one night does not say how well you recovered.",
        ),
    ),
    SLEEP(
        "Sleep and its stages", Made.ESTIMATE,
        "When you slept, and roughly how deeply.",
        listOf(
            "When: the ring says when it thinks you were in bed. Where it says nothing, the app looks for at least an hour of sleep signals. Two stretches less than an hour apart are one night, unless the ring says you were awake in between.",
            "If the ring sends no stages of its own, the app works them out for every half minute from pulse, HRV and movement.",
            "Clear movement is awake. At least six quiet minutes with a pulse low for that part of the night can be deep sleep.",
            "A high HRV, at the point in a cycle of about 90 minutes where dreaming usually comes, is REM. The rest is light sleep.",
            "Time asleep is everything but awake. Efficiency is the time asleep as a share of the time in bed.",
        ),
        listOf(
            "A ring is good at telling asleep from awake and much poorer at telling the stages apart. Deep sleep is the weakest.",
            "Lying quite still looks like sleep. A film on the sofa can be counted, and you can put it right on the day's page.",
            "It is measured on the finger. A sleep laboratory measures the brain.",
        ),
        listOf("de Zambotti and others, The sleep of the ring, Behavioral Sleep Medicine 2019"),
    ),
    SLEEP_SCORE(
        "Sleep score", Made.PUBLISHED,
        "How the night measures up against what sleep researchers recommend for your age, from 0 to 100.",
        listOf(
            "Time asleep counts 30%. From 7 to 9 hours is recommended for adults up to 64, and 7 to 8 after that.",
            "Efficiency counts 20%. 85% or more is good.",
            "Time awake in the night counts 15%. 20 minutes or less is good, and 30 from the age of 65.",
            "Time to fall asleep counts 10%. 15 minutes or less is good.",
            "Deep and REM sleep count 10% together, because they are the least sure.",
            "Pulse and HRV against your own earlier nights count 10%, and the number of awakenings 5%.",
            "What is missing is left out, and the rest is weighted up.",
        ),
        listOf(
            "The limits come from the papers below. How much each part weighs is this project's own choice.",
            "It is not Oura's sleep score and will not match it.",
            "Until you have saved your age in the profile, you are taken to be 30.",
        ),
        listOf(
            "Hirshkowitz and others, National Sleep Foundation's sleep time duration recommendations, Sleep Health 2015",
            "Ohayon and others, National Sleep Foundation's sleep quality recommendations, Sleep Health 2017",
            "Boulos and others, Normal polysomnography parameters in healthy adults, Lancet Respiratory Medicine 2019",
        ),
    ),
    SLEEP_DEBT(
        "Sleep debt and your need", Made.ESTIMATE,
        "How much sleep you are behind, counted over the last 14 days.",
        listOf(
            "What you need is your own average over the last 90 days, without the unusually short and long ones. It is kept between 7 and 9 hours and rounded to a quarter. Until there are 14 days it is 8 hours. A need you set yourself goes before all of that, for every day.",
            "All sleep that ended on a day counts, naps too.",
            "Each day's shortfall is added up. The newest day counts in full and the oldest a quarter. A longer night pays back.",
            "The sum is rounded to 45 minutes and stops at 10 hours.",
        ),
        listOf(
            "It takes at least 5 days with sleep before it is shown.",
            "The need is what you usually sleep, which is not quite the same as what your body would ask for.",
            "The way of counting follows the Oura app, as the open_oura project found it.",
        ),
    ),
    TEMPERATURE(
        "Skin temperature", Made.MEASURED,
        "How warm the skin of your finger was in the night. The change from your usual is what matters, not the number itself.",
        listOf(
            "The ring measures it all night. The app evens out single jumps and cuts the night into stretches of 30 measurements.",
            "It finds the highest of each stretch. The night's number is the second highest of those.",
            "A stretch where it jumps by 2.5 °C (4.5 °F) or more is left out: the ring was probably off, or the hand out in the cold.",
        ),
        listOf(
            "It is not your body's temperature and cannot show a fever by itself.",
            "The bedroom, the duvet, alcohol and the menstrual cycle move it too.",
        ),
    ),
    OXYGEN(
        "Blood oxygen", Made.ESTIMATE,
        "How much oxygen your blood carried in the night, in percent.",
        listOf(
            "The ring shines two colours of light through the skin and sends how differently they come back.",
            "The app turns that into percent with the curve from Oura's own app, as the open_oura project found it, and keeps it between 85 and 100.",
            "The night's number is the average of it all.",
        ),
        listOf(
            "Single dips are often the hand lying awkwardly.",
            "It is not a medical measurement. If you are worried about your breathing at night, ask a doctor and do not go by this.",
        ),
    ),
    ACTIVITY(
        "Activity, steps and calories", Made.ESTIMATE,
        "How much you moved, minute by minute.",
        listOf(
            "The ring sends one number for every minute, a MET: 1 is sitting still, 3 a brisk walk, and 6 and up a run.",
            "Minutes at 3 or more are active, and from 1.5 to 3 lightly active.",
            "On the move is ten such active minutes or more. Pauses of up to two minutes do not break it.",
            "Steps are worked out, not counted: 105 for a minute at walking effort and 150 for a minute at running effort. The distance is 76 cm a step.",
            "Active calories are the effort above rest times your weight. The total adds what a body like yours burns at rest, by Schofield's formula.",
            "If you say that a stretch was a ride, it keeps its effort and loses its steps.",
        ),
        listOf(
            "The ring cannot tell a walk from a ride, and pushing a trolley or carrying something fools it.",
            "Calories from a wearable are often far off. Use them to compare one day with another.",
        ),
    ),
    SYMPTOMS(
        "Symptom radar", Made.OWN,
        "Whether last night stands out from your own nights in the way it often does when an illness is on its way.",
        listOf(
            "Four signs are watched: skin temperature, lowest pulse, HRV and breathing rate.",
            "Each is compared with the middle of your own nights before it, and with how much it usually swings.",
            "A sign counts when it is at least 2 swings away in the worrying direction: warmer, a higher pulse, a lower HRV or faster breathing.",
            "One or two make a small warning. Three make a large one, and so do two when one of them is at least 3 swings away.",
        ),
        listOf(
            "It needs at least 7 nights.",
            "A late meal, alcohol, hard training or a warm room look the same.",
            "It is a hint and not a diagnosis. No warning does not mean that you are well.",
        ),
        listOf(
            "The four signs come from studies of wearables and COVID-19: Mishra and others, Nature Biomedical Engineering 2020; " +
                "Radin and others, Lancet Digital Health 2020; Natarajan and others, npj Digital Medicine 2020",
        ),
    ),
    FITNESS(
        "Fitness", Made.ESTIMATE,
        "VO₂max, how much oxygen your body can use when it works its hardest.",
        listOf(
            "It is worked out from your age, sex and weight alone, by a published formula (Jackson).",
            "Nothing the ring measures goes into it.",
        ),
        listOf(
            "It is what is common for someone like you, not a measurement of you. Training will not move it, but a change in weight will.",
        ),
    ),
    BATTERY(
        "Battery", Made.MEASURED,
        "What the ring's battery holds, how long that lasts, and how fast it charges.",
        listOf(
            "The ring reports its level by itself, in percent. The chart shows those levels.",
            "A charge is a level that rises by at least 3. The ring does not say when it is on the charger. A rise under 5 is a top-up and is not listed.",
            "How fast it runs down is what it has lost since the last charge, divided by the time. It takes at least 12 hours and 4 percent. Usually is the same over all charges in the last 90 days.",
            "The time left is today's level at the pace of this charge, or at the usual pace when this one has just begun.",
            "How fast it charges is counted only where levels came less than 30 minutes apart, so that waiting for the charger is not part of it.",
        ),
        listOf(
            "The last levels come with a sync. Between syncs the app counts on from the newest one.",
            "Blood oxygen, exercise pulse and live measurements use more, so a busy day shortens the time left.",
            "Charging slows down towards full, so the last part takes longer than the average says.",
        ),
    ),
    ANSWERS(
        "What your answers do", Made.YOURS,
        "Every guess can be put right, and what the ring missed can be added. Your answer always wins over the guess.",
        listOf(
            "A sleep you corrected gets your times, and everything built on it is worked out again: HRV, sleep debt, readiness and energy.",
            "A sleep you said was not one is left out of all of it.",
            "A sleep you added counts as slept. If the ring has enough from it, it gets stages too.",
            "An activity you added counts as a calm one of its kind where the ring has nothing.",
            "The app's guess is kept beside your answer, so you can go back to it, and so the guessing can be made better with real examples.",
        ),
        listOf("The app does not learn from your answers by itself yet."),
    ),
    ;

    /** Where a number comes from, which says how much to trust it. */
    enum class Made(val label: String, val about: String) {
        MEASURED("Measured", "The ring measured this. Ringpile sums it up."),
        ESTIMATE("An estimate", "Worked out from what the ring measured. Good for following yourself, not exact."),
        PUBLISHED("From research", "Built on limits from published papers."),
        OWN("Ringpile's own recipe", "Built on what research points to, with amounts chosen by this project."),
        YOURS("From you", "What you tell the app."),
    }

    companion object {
        fun of(kind: VitalKind): How = when (kind) {
            VitalKind.HRV -> HRV
            VitalKind.HEART_RATE -> PULSE
            VitalKind.TEMP -> TEMPERATURE
            VitalKind.OXYGEN -> OXYGEN
            VitalKind.READINESS -> READINESS
            VitalKind.ENERGY -> ENERGY
        }
    }
}

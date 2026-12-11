# Item type: EXPRESSION (発話表現: what to say in a pictured situation)

On the real test the learner sees a picture (an arrow marks the person who speaks), hears a short description of the situation and chooses what that person says. Our v1 app has no pictures yet: `situationVi` describes the situation in Vietnamese and `visualScene` describes the picture so that it can be drawn later.

Structure:
1. Narrator: one or two short lines describing the situation in Japanese (for example 友達の本を借りたいです。), then the question 何と言いますか。
2. Three SPOKEN options: one short utterance each, as the arrowed person would say it.

Exactly one option has both the right function (ask, offer, ask permission, apologise, thank, decline, greet) and the right politeness for the relationship shown. The others differ in function, direction (〜てもらう / 〜てあげる, 貸す / 借りる) or register, as instructed below.
The non-narrator speaker count is the arrowed person (1). Give that speaker an entry in `speakers` even though their lines are the spoken options.
`visualScene` is required: setting, people, who the arrow points to, the object or action involved.
`situationVi` is required.
audioScript: instruction (situation), question, options, pause.

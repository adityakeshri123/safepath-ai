"""SafePath AI — isolated evaluation spikes.

Throw-away, decision-support experiments that live OUTSIDE the serving path and
the training pipeline. Nothing here is imported by `app/` or by the trainer; a
spike only *reads* the committed artifacts + shared feature code to answer a
question with numbers. See each script's module docstring.
"""

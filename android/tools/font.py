#!/usr/bin/env python3
"""Cuts the Geist typeface down to what the panel draws: android/assets/Geist.ttf.

Needs fonttools and the variable Geist font: python3 font.py Geist[wght].ttf ../assets/Geist.ttf
Regular covers ASCII and a few symbols. Light and medium exist only for the characters that use them.
"""
import sys

from fontTools import subset
from fontTools.ttLib import TTFont, newTable
from fontTools.ttLib.scaleUpem import scale_upem
from fontTools.ttLib.tables._f_v_a_r import Axis
from fontTools.ttLib.tables.TupleVariation import TupleVariation
from fontTools.varLib import instancer

CHARACTERS = [*range(0x20, 0x7F), *map(ord, "°–…↑↓")]
LIGHT = "0123456789.,–"
MEDIUM = "CPU GPU RAM Connecting Mac not responding"
UNITS_PER_EM = 500
LICENSE = "This Font Software is licensed under the SIL Open Font License, Version 1.1."


def cut(source, weight, keep_kerning=False):
    font = instancer.instantiateVariableFont(
        TTFont(source), {"wght": weight}, overlap=instancer.OverlapMode.KEEP_AND_DONT_SET_FLAGS)
    options = subset.Options(hinting=False, notdef_outline=False, glyph_names=False, name_IDs=[0, 13, 14])
    options.layout_features = ["kern"] if keep_kerning else []
    options.drop_tables += ["STAT", "gasp", "MVAR", "GDEF", "GSUB"]
    subsetter = subset.Subsetter(options)
    subsetter.populate(unicodes=CHARACTERS)
    subsetter.subset(font)
    scale_upem(font, UNITS_PER_EM)
    return font


def points(font, glyph):
    return font["glyf"]._getCoordinatesAndControls(glyph, font["hmtx"].metrics)


def variation(base, other, glyph, region):
    start, control = points(base, glyph)
    deltas = [(b[0] - a[0], b[1] - a[1]) for a, b in zip(start, points(other, glyph)[0])]
    result = TupleVariation({"wght": region}, deltas)
    result.optimize(start, control.endPts, isComposite=control.numberOfContours == -1)
    return result


def main(source, target):
    light, font, medium = cut(source, 300), cut(source, 400, keep_kerning=True), cut(source, 500)
    weights = ((LIGHT, light, (-1, -1, 0)), (MEDIUM, medium, (0, 1, 1)))
    shapes = newTable("gvar")
    shapes.version, shapes.reserved, shapes.variations = 1, 0, {}
    for characters, other, region in weights:
        glyphs = {font.getBestCmap()[ord(c)] for c in characters}
        # The letter i is made of two other glyphs.
        for glyph in glyphs.union(*(font["glyf"][g].getComponentNames(font["glyf"]) for g in glyphs)):
            shapes.variations.setdefault(glyph, []).append(variation(font, other, glyph, region))
    weight = Axis()
    weight.axisTag, weight.axisNameID = "wght", 0
    weight.minValue, weight.defaultValue, weight.maxValue = 300, 400, 500
    axes = newTable("fvar")
    axes.axes, axes.instances = [weight], []
    font["fvar"], font["gvar"] = axes, shapes
    font["name"].setName(LICENSE, 13, 3, 1, 0x409)
    font["post"].formatType = 3
    font.save(target)


if __name__ == "__main__":
    main(*sys.argv[1:])

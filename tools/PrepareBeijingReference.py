#!/usr/bin/env python3
"""Compose the offline Beijing map from the original reference and saved layout."""

import argparse
import hashlib
import json
from pathlib import Path

from PIL import Image, ImageDraw


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("original", type=Path)
    parser.add_argument("layout", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()

    reference = json.loads(args.layout.read_text(encoding="utf-8"))["reference"]
    if hashlib.sha256(args.original.read_bytes()).hexdigest() != reference["originalSha256"]:
        raise ValueError("Original reference digest does not match the layout")
    with Image.open(args.original) as original:
        if list(original.size) != reference["originalSize"]:
            raise ValueError("Original reference dimensions do not match the layout")
        image = original.crop(tuple(reference["crop"])).resize(
            (reference["width"], reference["height"]), Image.Resampling.LANCZOS
        ).convert("RGB")
        drawing = ImageDraw.Draw(image)
        for left, top, right, bottom in reference["clearRegions"]:
            drawing.rectangle((left, top, right - 1, bottom - 1), fill="white")
        legend = reference["legend"]
        left, top, right, bottom = legend["destination"]
        detail = original.crop(tuple(legend["sourceCrop"])).resize(
            (right - left, bottom - top), Image.Resampling.LANCZOS
        ).convert("RGB")
        image.paste(detail, (left, top))
        args.output.parent.mkdir(parents=True, exist_ok=True)
        image.save(args.output, format="JPEG", quality=95, subsampling=0)

    digest = hashlib.sha256(args.output.read_bytes()).hexdigest()
    print(f"Prepared {reference['width']}x{reference['height']} reference: {args.output}")
    print(f"SHA-256: {digest}")


if __name__ == "__main__":
    main()

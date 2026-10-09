#!/usr/bin/env python3
"""Builds app/src/main/assets/{airports,runways}.geojson from OurAirports (public domain).

Usage: python3 tools/build_airports.py <airports.csv> <runways.csv>
Download the CSVs from https://davidmegginson.github.io/ourairports-data/
"""
import csv
import json
import os
import sys

OUT = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets")


def main(airports_csv, runways_csv):
    keep = {}
    features = []
    with open(airports_csv, newline="", encoding="utf-8") as f:
        for row in csv.DictReader(f):
            if row["type"] not in ("large_airport", "medium_airport"):
                continue
            try:
                lat, lon = round(float(row["latitude_deg"]), 5), round(float(row["longitude_deg"]), 5)
            except ValueError:
                continue
            ident = row["icao_code"] or row["gps_code"] or row["ident"]
            keep[row["id"]] = ident
            features.append({
                "type": "Feature",
                "geometry": {"type": "Point", "coordinates": [lon, lat]},
                "properties": {
                    "ident": ident,
                    "iata": row["iata_code"],
                    "name": row["name"],
                    "size": 2 if row["type"] == "large_airport" else 1,
                    "label": row["iata_code"] or ident,
                },
            })
    runways = []
    with open(runways_csv, newline="", encoding="utf-8") as f:
        for row in csv.DictReader(f):
            if row["airport_ref"] not in keep or row["closed"] == "1":
                continue
            try:
                a = [round(float(row["le_longitude_deg"]), 5), round(float(row["le_latitude_deg"]), 5)]
                b = [round(float(row["he_longitude_deg"]), 5), round(float(row["he_latitude_deg"]), 5)]
            except ValueError:
                continue
            runways.append({
                "type": "Feature",
                "geometry": {"type": "LineString", "coordinates": [a, b]},
                "properties": {"name": f'{row["le_ident"]}/{row["he_ident"]}'},
            })
    for name, feats in (("airports", features), ("runways", runways)):
        with open(os.path.join(OUT, f"{name}.geojson"), "w", encoding="utf-8") as f:
            json.dump({"type": "FeatureCollection", "features": feats}, f, separators=(",", ":"), ensure_ascii=False)
        print(name, len(feats))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])

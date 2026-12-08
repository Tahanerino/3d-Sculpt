package com.tahanerino.sculpt3d;

import javafx.geometry.Point3D;
import javafx.scene.PerspectiveCamera;
import javafx.scene.SubScene;
import javafx.scene.transform.NonInvertibleTransformException;
import javafx.scene.transform.Transform;

public class ViewProjector {

    private final PerspectiveCamera camera;
    private final javafx.scene.Node cameraParent;
    private final SubScene subScene;

    public ViewProjector(CameraRig rig, SubScene subScene) {
        this.camera = rig.camera;
        this.cameraParent = rig.node;
        this.subScene = subScene;
    }

    private Transform cameraToWorld() {
        return cameraParent.getLocalToParentTransform();
    }

    private double focalPixels() {
        return subScene.getHeight() / 2 / Math.tan(Math.toRadians(camera.getFieldOfView()) / 2);
    }

    public Vec3 cameraPosition() {
        Point3D p = cameraToWorld().transform(0, 0, 0);
        return new Vec3(p.getX(), p.getY(), p.getZ());
    }

    public Vec3 forward() {
        Point3D d = cameraToWorld().deltaTransform(0, 0, 1);
        return new Vec3(d.getX(), d.getY(), d.getZ()).normalized();
    }

    public double[] project(Vec3 world) {
        try {
            Point3D c = cameraToWorld().inverseTransform(world.x, world.y, world.z);
            if (c.getZ() <= camera.getNearClip()) return null;
            double f = focalPixels();
            return new double[]{
                    subScene.getWidth() / 2 + c.getX() / c.getZ() * f,
                    subScene.getHeight() / 2 + c.getY() / c.getZ() * f
            };
        } catch (NonInvertibleTransformException e) {
            return null;
        }
    }

    public Vec3[] ray(double sx, double sy) {
        double f = focalPixels();
        Point3D d = cameraToWorld().deltaTransform(
                (sx - subScene.getWidth() / 2) / f,
                (sy - subScene.getHeight() / 2) / f,
                1);
        return new Vec3[]{cameraPosition(), new Vec3(d.getX(), d.getY(), d.getZ()).normalized()};
    }
}

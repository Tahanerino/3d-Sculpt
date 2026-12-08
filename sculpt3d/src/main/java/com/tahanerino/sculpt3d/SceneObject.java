package com.tahanerino.sculpt3d;

import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.transform.Rotate;
import javafx.scene.transform.Scale;
import javafx.scene.transform.Translate;

import java.util.List;

public abstract class SceneObject {

    public String label = "Object";

    public final Translate translate = new Translate(0, 0, 0);
    public final Rotate rotateX = new Rotate(0, Rotate.X_AXIS);
    public final Rotate rotateY = new Rotate(0, Rotate.Y_AXIS);
    public final Rotate rotateZ = new Rotate(0, Rotate.Z_AXIS);
    public final Scale scale = new Scale(1, 1, 1);
    protected final Group node = new Group();

    protected SceneObject() {
        node.getTransforms().addAll(translate, rotateZ, rotateY, rotateX, scale);
    }

    public Group getNode() { return node; }

    public abstract List<? extends Node> getPickables();

    public abstract void setSelected(boolean selected);

    public Vec3 toWorld(Vec3 local) {
        javafx.geometry.Point3D w = node.getLocalToParentTransform().transform(local.x, local.y, local.z);
        return new Vec3(w.getX(), w.getY(), w.getZ());
    }

    public Vec3 toLocal(Vec3 world) {
        try {
            javafx.geometry.Point3D l = node.getLocalToParentTransform().inverseTransform(world.x, world.y, world.z);
            return new Vec3(l.getX(), l.getY(), l.getZ());
        } catch (javafx.scene.transform.NonInvertibleTransformException e) {
            return new Vec3(world);
        }
    }

    public void resetTransform() {
        translate.setX(0); translate.setY(0); translate.setZ(0);
        rotateX.setAngle(0); rotateY.setAngle(0); rotateZ.setAngle(0);
        scale.setX(1); scale.setY(1); scale.setZ(1);
    }

    public double[] snapshotTransform() {
        return new double[]{
                translate.getX(), translate.getY(), translate.getZ(),
                rotateX.getAngle(), rotateY.getAngle(), rotateZ.getAngle(),
                scale.getX(), scale.getY(), scale.getZ()
        };
    }

    public void restoreTransform(double[] t) {
        translate.setX(t[0]); translate.setY(t[1]); translate.setZ(t[2]);
        rotateX.setAngle(t[3]); rotateY.setAngle(t[4]); rotateZ.setAngle(t[5]);
        scale.setX(t[6]); scale.setY(t[7]); scale.setZ(t[8]);
    }
}
